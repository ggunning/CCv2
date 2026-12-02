package com.casi.serviceocc.direct;

import com.casi.serviceocc.ssc.SscCaseClient;
import com.casi.serviceocc.ssc.SscCaseClient.Entity;
import com.casi.serviceocc.ssc.SscCaseClient.SscException;
import com.fasterxml.jackson.databind.JsonNode;
import de.hybris.platform.commerceservices.enums.CustomerType;
import de.hybris.platform.core.model.order.AbstractOrderEntryModel;
import de.hybris.platform.core.model.order.OrderModel;
import de.hybris.platform.core.model.user.CustomerModel;
import de.hybris.platform.servicelayer.search.FlexibleSearchQuery;
import de.hybris.platform.servicelayer.search.FlexibleSearchService;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.log4j.Logger;

/**
 * CASI Direct product registration. A registered kit is a registered product in SAP Sales and Service Cloud, owned
 * by the consumer's individual customer (field individualCustomer: SSC refuses an individual customer as "account"),
 * with its serial number, the purchase date (referenceDate), the CASI 2-year product warranty and a description
 * that carries what SSC has no field for:
 *   "Bought at CASI Direct, order 00001234. Update Plan until 2028-12-01 (orders 00001234, 00001240)."
 * Warranty end = purchase date + casiserviceocc.direct.warrantyYears (SSC warranties have no dates).
 * An Update Plan (casiserviceocc.direct.plans) adds a year to one kit; the Kit + Plan (casiserviceocc.direct.planIncluded)
 * comes with its first year. A plan bought when no kit needs one stays "not linked" until the consumer picks a kit.
 *
 *  - registerOrder: after an order went to S/4, every registrable item of a consumer with an account gets a new
 *    serial and is registered; plans in the order are linked. Repeatable: an order already noted on a kit is skipped.
 *  - register: a kit bought elsewhere or given as a present, by the serial printed in the box (CasiSerials).
 *  - linkPlan: a not-linked plan of one of the consumer's orders to one of their kits.
 * Registered products cannot be deleted in SSC once ACTIVE (only set OBSOLETE), so nothing here deletes.
 */
public class ProductRegistrationService
{
	private static final Logger LOG = Logger.getLogger(ProductRegistrationService.class);
	private static final String SERVICE = "registered-product-service/registeredProducts";
	private static final Pattern ORDER_MARK = Pattern.compile("CASI Direct, order ([0-9A-Za-z_\\-]{1,40})");
	private static final Pattern PLAN_MARK = Pattern.compile("Update Plan until (\\d{4}-\\d{2}-\\d{2}) \\(([^)]*)\\)\\.?");
	private static final String INCLUDED = "included";
	private static final Set<String> GONE = Set.of("OBSOLETE", "BLOCKED");
	private static final long CACHE_MILLIS = 10 * 60 * 1000L;

	private SscCaseClient sscClient;
	private ConsumerAccountService consumerAccountService;
	private FlexibleSearchService flexibleSearchService;
	private final Map<String, Object[]> cache = new ConcurrentHashMap<>();

	/** Where a kit was bought, as the registration form offers it. */
	public static final Map<String, String> PURCHASED_AT = Map.of("store", "Bought in a store", "gift", "A gift",
			"online", "Bought online elsewhere");

	// ------------------------------------------------------------------------------------------- reading

	/** {products:[...], unlinkedPlans:[{order, count}], registrable:[{code, prefix}]} of this consumer. */
	public Map<String, Object> overview(final CustomerModel customer)
	{
		final String owner = owner(customer);
		final List<Map<String, Object>> products = new ArrayList<>();
		for (final JsonNode row : registered(owner))
		{
			products.add(toProduct(row));
		}
		final Map<String, Object> body = new LinkedHashMap<>();
		body.put("products", products);
		body.put("unlinkedPlans", unlinkedPlans(customer, registered(owner)));
		final List<Map<String, String>> registrable = new ArrayList<>();
		CasiSerials.registrable().forEach((code, prefix) -> registrable.add(Map.of("code", code, "prefix", prefix)));
		body.put("registrable", registrable);
		body.put("warrantyYears", warrantyYears());
		return body;
	}

	// ------------------------------------------------------------------------------------------- writing

	/** Registers a kit by its serial; returns the product as overview() shows it. */
	public Map<String, Object> register(final CustomerModel customer, final String serialInput, final String purchaseDate,
			final String purchasedAt)
	{
		final String serial = CasiSerials.normalize(serialInput);
		final String productCode = CasiSerials.productFor(serial);
		if (productCode == null)
		{
			throw new SscException(400, "That is not a CASI serial number. It looks like CASI-SK-7K4Q-92XD and is printed inside the box lid.");
		}
		final LocalDate bought = date(purchaseDate);
		final String where = PURCHASED_AT.getOrDefault(purchasedAt == null ? "" : purchasedAt, PURCHASED_AT.get("store"));
		final String owner = owner(customer);
		return toProduct(create(owner, serial, productCode, bought, where + ".", included(productCode, bought, null)));
	}

	/** Links one not-linked Update Plan of this order to the kit with this serial; returns the kit. */
	public Map<String, Object> linkPlan(final CustomerModel customer, final String serialInput, final String orderCode)
	{
		final String owner = owner(customer);
		final List<JsonNode> kits = registered(owner);
		final String serial = CasiSerials.normalize(serialInput);
		final JsonNode kit = kits.stream().filter(k -> serial.equals(k.path("serialId").asText())).findFirst()
				.orElseThrow(() -> new SscException(404, "None of your registered products has the serial number " + serialInput));
		final Map<String, Integer> open = unlinkedPlans(customer, kits).stream()
				.collect(Collectors.toMap(p -> (String) p.get("order"), p -> (Integer) p.get("count")));
		if (open.getOrDefault(orderCode, 0) < 1)
		{
			throw new SscException(400, "Order " + orderCode + " has no Update Plan left to link");
		}
		return toProduct(addPlan(kit, orderCode, CasiDirect.today()));
	}

	/**
	 * Registers the kits of an order that went to S/4 and links its plans. For a consumer with an account only (a
	 * guest's order is registered once they keep their account: registerOrders). Never throws; returns what it did.
	 */
	public List<String> registerOrder(final OrderModel order)
	{
		final List<String> done = new ArrayList<>();
		try
		{
			if (!(order.getUser() instanceof CustomerModel) || CustomerType.GUEST.equals(((CustomerModel) order.getUser()).getType())
					|| !CasiDirect.isDirectStore(order.getStore()))
			{
				return done;
			}
			final CustomerModel customer = (CustomerModel) order.getUser();
			final String owner = consumerAccountService.findIndividualCustomerId(customer.getCustomerID());
			if (owner == null)
			{
				LOG.info("CASI Direct: order " + order.getCode() + ": no individual customer yet, kits not registered");
				return done;
			}
			final List<JsonNode> kits = registered(owner);
			final LocalDate bought = order.getDate() == null ? CasiDirect.today()
					: order.getDate().toInstant().atZone(CasiDirect.zone()).toLocalDate();
			final boolean alreadyRegistered = kits.stream().anyMatch(k -> order.getCode().equals(orderOf(k)));
			final List<JsonNode> fresh = new ArrayList<>();
			if (!alreadyRegistered)
			{
				for (final AbstractOrderEntryModel entry : order.getEntries())
				{
					final String code = entry.getProduct() == null ? null : entry.getProduct().getCode();
					if (code == null || !CasiSerials.registrable().containsKey(code))
					{
						continue;
					}
					for (long i = 0; i < Math.min(20, entry.getQuantity() == null ? 0 : entry.getQuantity()); i++)
					{
						final JsonNode created = create(owner, CasiSerials.generate(code), code, bought,
								"Bought at CASI Direct, order " + order.getCode() + ".", included(code, bought, order.getCode()));
						fresh.add(created);
						done.add(created.path("serialId").asText());
					}
				}
			}
			// plans of this order that are not linked yet: the order's own kits without a plan first, then the oldest
			// a kit created a moment ago is not in Sales and Service Cloud's list yet: add the new ones ourselves
			final List<JsonNode> all = new ArrayList<>(registered(owner));
			for (final JsonNode kit : fresh)
			{
				if (all.stream().noneMatch(k -> k.path("id").asText().equals(kit.path("id").asText())))
				{
					all.add(0, kit);
				}
			}
			long open = plansIn(order) - all.stream().mapToLong(k -> plansFrom(k).stream().filter(order.getCode()::equals).count()).sum();
			for (int round = 0; open > 0 && round < 20; round++)
			{
				final JsonNode target = all.stream().filter(k -> planUntil(k) == null && order.getCode().equals(orderOf(k))).findFirst()
						.orElse(all.stream().filter(k -> planUntil(k) == null).reduce((a, b) -> b).orElse(null));
				if (target == null)
				{
					break; // no kit needs a plan: the consumer links it on My products
				}
				final JsonNode updated = addPlan(target, order.getCode(), bought);
				all.replaceAll(k -> k.path("id").asText().equals(updated.path("id").asText()) ? updated : k);
				done.add("plan -> " + target.path("serialId").asText());
				open--;
			}
			if (!done.isEmpty())
			{
				LOG.info("CASI Direct: order " + order.getCode() + " registered: " + done);
			}
		}
		catch (final RuntimeException e)
		{
			LOG.warn("CASI Direct: products of order " + order.getCode() + " not registered: " + e.getMessage());
			done.add("failed: " + e.getMessage());
		}
		return done;
	}

	/** registerOrder for every order of this consumer that went to S/4 (a guest who just kept their account). */
	public List<String> registerOrders(final CustomerModel customer)
	{
		final List<String> done = new ArrayList<>();
		for (final OrderModel order : orders(customer))
		{
			if (DirectOrderExporter.SENT.equals(order.getCasiS4ExportStatus()))
			{
				done.addAll(registerOrder(order));
			}
		}
		return done;
	}

	// ------------------------------------------------------------------------------------------- SSC

	private JsonNode create(final String owner, final String serial, final String productCode, final LocalDate bought,
			final String where, final String plan)
	{
		final JsonNode existing = sscClient.get(SERVICE + "?$top=5&$filter=" + SscCaseClient.encode("serialId eq " + CasiDirect.literal(serial)));
		for (final JsonNode row : existing)
		{
			if (!GONE.contains(row.path("status").asText()))
			{
				throw new SscException(409, owner.equals(row.path("individualCustomer").path("id").asText())
						? "You have registered " + serial + " already"
						: serial + " is registered to someone else. If this is your box, please contact us");
			}
		}
		final Map<String, Object> body = new LinkedHashMap<>();
		body.put("individualCustomer", Map.of("id", owner));
		body.put("referenceProduct", Map.of("id", productId(productCode)));
		body.put("serialId", serial);
		// SSC keeps the purchase date as a timestamp: the calendar day at midnight UTC (read back the same way)
		body.put("referenceDate", bought + "T00:00:00Z");
		body.put("status", "ACTIVE");
		final String warranty = warrantyId();
		if (warranty != null)
		{
			body.put("warranty", Map.of("id", warranty));
		}
		body.put("descriptions", List.of(description(where + (plan == null ? "" : " " + plan))));
		return sscClient.post(SERVICE, body);
	}

	private JsonNode addPlan(final JsonNode kit, final String orderCode, final LocalDate from)
	{
		final LocalDate until = planUntil(kit);
		final LocalDate start = until != null && until.isAfter(from) ? until : from;
		final List<String> orders = new ArrayList<>(plansFrom(kit));
		orders.add(orderCode);
		final String text = description(kit).replaceAll(PLAN_MARK.pattern(), "").strip();
		final String plan = "Update Plan until " + start.plusYears(1) + " (" + (orders.size() > 1 ? "orders " : "order ") + String.join(", ", orders) + ").";
		final String id = kit.path("id").asText();
		final Entity current = sscClient.getEntity(SERVICE + "/" + id);
		// this service wants the ETag without its quotes
		final String etag = current.getEtag() == null ? null : current.getEtag().replace("\"", "");
		sscClient.patch(SERVICE + "/" + id, Map.of("descriptions", List.of(description((text + " " + plan).strip()))), etag);
		return sscClient.getEntity(SERVICE + "/" + id).getValue();
	}

	private List<JsonNode> registered(final String owner)
	{
		final JsonNode rows = sscClient.get(SERVICE + "?$top=100&$orderby=" + SscCaseClient.encode("referenceDate desc") + "&$filter="
				+ SscCaseClient.encode("individualCustomer/id eq " + CasiDirect.literal(owner)));
		final List<JsonNode> kits = new ArrayList<>();
		rows.forEach(r -> {
			if (!GONE.contains(r.path("status").asText()))
			{
				kits.add(r);
			}
		});
		return kits;
	}

	private String owner(final CustomerModel customer)
	{
		if (customer == null || CustomerType.GUEST.equals(customer.getType()))
		{
			throw new SscException(403, "Sign in to register a product");
		}
		final String owner = consumerAccountService.findIndividualCustomerId(customer.getCustomerID());
		if (owner == null)
		{
			throw new SscException(409, "Your customer account is still being set up. Please try again in a moment");
		}
		return owner;
	}

	private String productId(final String code)
	{
		final String key = "product:" + code;
		final Object cached = cached(key);
		if (cached != null)
		{
			return (String) cached;
		}
		final JsonNode found = sscClient.get("product-service/products?$top=1&$filter=" + SscCaseClient.encode("displayId eq " + CasiDirect.literal(code)));
		if (!found.isArray() || found.isEmpty())
		{
			throw new SscException(500, "Product " + code + " is not in Sales and Service Cloud");
		}
		return (String) cache(key, found.get(0).path("id").asText());
	}

	/** The warranty named in casiserviceocc.direct.warranty, or null (then products are registered without one). */
	private String warrantyId()
	{
		final Object cached = cached("warranty");
		if (cached != null)
		{
			return ((String) cached).isEmpty() ? null : (String) cached;
		}
		final String name = CasiDirect.setting("warranty", "CASI 2-year product warranty");
		String id = "";
		for (final JsonNode row : sscClient.get("warranty-service/warranties?$top=100"))
		{
			if (name.equalsIgnoreCase(row.path("description").asText()) && "ACTIVE".equals(row.path("status").asText("ACTIVE")))
			{
				id = row.path("id").asText();
				break;
			}
		}
		if (id.isEmpty())
		{
			LOG.warn("CASI Direct: no warranty '" + name + "' in Sales and Service Cloud");
		}
		return ((String) cache("warranty", id)).isEmpty() ? null : id;
	}

	// ------------------------------------------------------------------------------------------- shapes

	private Map<String, Object> toProduct(final JsonNode row)
	{
		final Map<String, Object> product = new LinkedHashMap<>();
		product.put("serial", row.path("serialId").asText());
		product.put("code", row.path("referenceProduct").path("displayId").asText());
		product.put("name", row.path("referenceProduct").path("description").asText());
		product.put("status", row.path("status").asText());
		final LocalDate bought = referenceDate(row);
		product.put("purchaseDate", bought == null ? null : bought.toString());
		final boolean warranty = !row.path("warranty").path("id").asText("").isEmpty();
		product.put("warranty", warranty ? row.path("warranty").path("name").asText() : null);
		product.put("warrantyUntil", warranty && bought != null ? bought.plusYears(warrantyYears()).toString() : null);
		final LocalDate plan = planUntil(row);
		product.put("planUntil", plan == null ? null : plan.toString());
		product.put("planActive", plan != null && !plan.isBefore(CasiDirect.today()));
		product.put("order", orderOf(row));
		product.put("description", description(row));
		product.put("registeredOn", row.path("adminData").path("createdOn").asText(null));
		return product;
	}

	private List<Map<String, Object>> unlinkedPlans(final CustomerModel customer, final List<JsonNode> kits)
	{
		final List<Map<String, Object>> open = new ArrayList<>();
		for (final OrderModel order : orders(customer))
		{
			final long used = kits.stream().mapToLong(k -> plansFrom(k).stream().filter(order.getCode()::equals).count()).sum();
			final long left = plansIn(order) - used;
			if (left > 0)
			{
				final Map<String, Object> plan = new LinkedHashMap<>();
				plan.put("order", order.getCode());
				plan.put("count", (int) left);
				plan.put("date", order.getDate() == null ? null : order.getDate().toInstant().atZone(CasiDirect.zone()).toLocalDate().toString());
				open.add(plan);
			}
		}
		return open;
	}

	private static long plansIn(final OrderModel order)
	{
		final Set<String> plans = Arrays.stream(CasiDirect.setting("plans", "CASI-D-PLAN").split(",")).map(String::trim).collect(Collectors.toSet());
		return order.getEntries().stream().filter(e -> e.getProduct() != null && plans.contains(e.getProduct().getCode()))
				.mapToLong(e -> e.getQuantity() == null ? 0 : e.getQuantity()).sum();
	}

	/** The first year of the Update Plan that comes with the Kit + Plan. */
	private static String included(final String productCode, final LocalDate bought, final String orderCode)
	{
		final boolean withPlan = Arrays.stream(CasiDirect.setting("planIncluded", "CASI-D-BUNDLE").split(",")).map(String::trim)
				.anyMatch(productCode::equals);
		return withPlan ? "Update Plan until " + bought.plusYears(1) + " (" + INCLUDED + ")." : null;
	}

	private static String description(final JsonNode row)
	{
		return row.path("description").asText(row.path("descriptions").path(0).path("content").asText(""));
	}

	private static Map<String, Object> description(final String text)
	{
		return Map.of("content", CasiDirect.cut(text, 255), "languageCode", "en");
	}

	private static String orderOf(final JsonNode row)
	{
		final Matcher m = ORDER_MARK.matcher(description(row));
		return m.find() ? m.group(1) : null;
	}

	private static LocalDate planUntil(final JsonNode row)
	{
		final Matcher m = PLAN_MARK.matcher(description(row));
		return m.find() ? LocalDate.parse(m.group(1)) : null;
	}

	/** The orders whose plans are on this kit ("included" is not an order). */
	private static List<String> plansFrom(final JsonNode row)
	{
		final Matcher m = PLAN_MARK.matcher(description(row));
		if (!m.find())
		{
			return List.of();
		}
		return Arrays.stream(m.group(2).replaceFirst("^orders? ", "").split(",")).map(String::trim)
				.filter(s -> !s.isEmpty() && !INCLUDED.equals(s)).collect(Collectors.toList());
	}

	private static LocalDate referenceDate(final JsonNode row)
	{
		final String text = row.path("referenceDate").asText("");
		try
		{
			return text.isEmpty() ? null : Instant.parse(text).atZone(ZoneOffset.UTC).toLocalDate();
		}
		catch (final DateTimeParseException e)
		{
			return null;
		}
	}

	private static LocalDate date(final String text)
	{
		final LocalDate today = CasiDirect.today();
		if (text == null || text.isBlank())
		{
			return today;
		}
		try
		{
			final LocalDate date = LocalDate.parse(text.strip());
			if (date.isAfter(today) || date.isBefore(today.minusYears(10)))
			{
				throw new SscException(400, "Enter the date you bought it (not in the future)");
			}
			return date;
		}
		catch (final DateTimeParseException e)
		{
			throw new SscException(400, "Enter the purchase date as YYYY-MM-DD");
		}
	}

	private static int warrantyYears()
	{
		try
		{
			return Math.max(0, Integer.parseInt(CasiDirect.setting("warrantyYears", "2")));
		}
		catch (final NumberFormatException e)
		{
			return 2;
		}
	}

	private List<OrderModel> orders(final CustomerModel customer)
	{
		final FlexibleSearchQuery query = new FlexibleSearchQuery("SELECT {pk} FROM {Order} WHERE {user}=?user AND {versionID} IS NULL"
				+ " ORDER BY {date} DESC");
		query.addQueryParameter("user", customer);
		query.setCount(100);
		return flexibleSearchService.<OrderModel> search(query).getResult().stream()
				.filter(o -> CasiDirect.isDirectStore(o.getStore())).collect(Collectors.toList());
	}

	private Object cached(final String key)
	{
		final Object[] entry = cache.get(key);
		return entry != null && (Long) entry[1] > System.currentTimeMillis() ? entry[0] : null;
	}

	private Object cache(final String key, final Object value)
	{
		cache.put(key, new Object[] { value, System.currentTimeMillis() + CACHE_MILLIS });
		return value;
	}

	public void setSscClient(final SscCaseClient sscClient)
	{
		this.sscClient = sscClient;
	}

	public void setConsumerAccountService(final ConsumerAccountService consumerAccountService)
	{
		this.consumerAccountService = consumerAccountService;
	}

	public void setFlexibleSearchService(final FlexibleSearchService flexibleSearchService)
	{
		this.flexibleSearchService = flexibleSearchService;
	}
}
