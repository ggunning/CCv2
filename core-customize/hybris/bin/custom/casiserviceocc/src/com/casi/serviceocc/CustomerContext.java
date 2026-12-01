package com.casi.serviceocc;

import com.casi.serviceocc.direct.CasiDirect;
import com.casi.serviceocc.ssc.SscCaseClient;
import com.casi.serviceocc.ssc.SscCaseClient.SscException;
import com.fasterxml.jackson.databind.JsonNode;
import de.hybris.platform.b2b.model.B2BCustomerModel;
import de.hybris.platform.b2b.model.B2BUnitModel;
import de.hybris.platform.site.BaseSiteService;
import de.hybris.platform.commerceservices.enums.CustomerType;
import de.hybris.platform.core.model.order.OrderModel;
import de.hybris.platform.core.model.user.CustomerModel;
import de.hybris.platform.core.model.user.UserModel;
import de.hybris.platform.servicelayer.search.FlexibleSearchQuery;
import de.hybris.platform.servicelayer.search.FlexibleSearchService;
import de.hybris.platform.servicelayer.user.UserService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.springframework.http.ResponseEntity;

/**
 * Who the caller is for the self-service endpoints: the signed-in B2B customer, the customer number
 * of the company (the default B2B unit's uid = the S/4 sold-to party) and the Sales and Service Cloud
 * account that carries this number as an external ID. Everything a customer sees is limited to one
 * of the two.
 */
public class CustomerContext
{
	private static final Pattern CUSTOMER_NUMBER = Pattern.compile("[0-9A-Za-z]{1,10}");
	private static final long CACHE_MILLIS = 10 * 60 * 1000L;

	private final Map<String, Cached> cache = new ConcurrentHashMap<>();

	private UserService userService;
	private SscCaseClient sscClient;
	private BaseSiteService baseSiteService;
	private FlexibleSearchService flexibleSearchService;

	private static final class Cached
	{
		private final Object value;
		private final long until;

		Cached(final Object value)
		{
			this.value = value;
			this.until = System.currentTimeMillis() + CACHE_MILLIS;
		}
	}

	/**
	 * True for a consumer of CASI Direct (the B2C shop): a customer with an account who is not a B2B customer,
	 * on a CASI Direct site. Their S/4 documents are found through their orders in Commerce, because orders
	 * placed as a guest belong to the one-time customer in S/4, not to the consumer's own customer number.
	 */
	public boolean isConsumer()
	{
		final UserModel user = userService.getCurrentUser();
		return user instanceof CustomerModel && !(user instanceof B2BCustomerModel)
				&& !CustomerType.GUEST.equals(((CustomerModel) user).getType()) && !userService.isAnonymousUser(user)
				&& CasiDirect.isDirectSite(baseSiteService.getCurrentBaseSite());
	}

	/** A consumer's own S/4 customer number (Customer.customerID), or null while their account is not set up. */
	public String consumerNumber()
	{
		final UserModel user = userService.getCurrentUser();
		final String number = user instanceof CustomerModel ? ((CustomerModel) user).getCustomerID() : null;
		return number != null && CUSTOMER_NUMBER.matcher(number).matches() ? number : null;
	}

	/** S/4 sales order numbers of the consumer's orders in Commerce (newest first, 50 at most). */
	public List<String> consumerOrderNumbers()
	{
		final FlexibleSearchQuery query = new FlexibleSearchQuery("SELECT {pk} FROM {Order} WHERE {user} = ?user"
				+ " AND {casiS4SalesOrder} IS NOT NULL AND {versionID} IS NULL ORDER BY {creationtime} DESC");
		query.addQueryParameter("user", userService.getCurrentUser());
		query.setCount(50);
		final List<String> numbers = new ArrayList<>();
		for (final OrderModel order : flexibleSearchService.<OrderModel> search(query).getResult())
		{
			if (CUSTOMER_NUMBER.matcher(order.getCasiS4SalesOrder()).matches() && !numbers.contains(order.getCasiS4SalesOrder()))
			{
				numbers.add(order.getCasiS4SalesOrder());
			}
		}
		return numbers;
	}

	/** Customer number of the caller's company; 403 for anyone who is not a B2B customer with a unit. */
	public String customerNumber()
	{
		final UserModel user = userService.getCurrentUser();
		if (!(user instanceof B2BCustomerModel))
		{
			throw new SscException(403, "This is available to business customers only");
		}
		final B2BUnitModel unit = ((B2BCustomerModel) user).getDefaultB2BUnit();
		if (unit == null || unit.getUid() == null || !CUSTOMER_NUMBER.matcher(unit.getUid()).matches())
		{
			throw new SscException(403, "Your account has no business unit with a customer number");
		}
		return unit.getUid();
	}

	/**
	 * The field that names the owner on Sales and Service Cloud objects: "account" for a company, "individualCustomer"
	 * for a CASI Direct consumer (SSC files an individual customer posted as account under individualCustomer).
	 */
	public String ownerField()
	{
		return isConsumer() ? "individualCustomer" : "account";
	}

	/** Sales and Service Cloud account (id, displayId, name) of the caller's company. */
	@SuppressWarnings("unchecked")
	public Map<String, String> account()
	{
		if (isConsumer())
		{
			return individualCustomer();
		}
		final String customerNumber = customerNumber();
		final Object cached = cached("account:" + customerNumber);
		if (cached != null)
		{
			return (Map<String, String>) cached;
		}
		final JsonNode accounts = sscClient.get("account-service/accounts?$top=1&$filter="
				+ SscCaseClient.encode("externalIds/externalId eq '" + customerNumber + "'"));
		if (!accounts.isArray() || accounts.isEmpty())
		{
			throw new SscException(404, "Your company (customer " + customerNumber + ") is not set up in Sales and Service Cloud yet");
		}
		final Map<String, String> account = new LinkedHashMap<>();
		account.put("id", accounts.get(0).path("id").asText());
		account.put("displayId", accounts.get(0).path("displayId").asText());
		account.put("name", accounts.get(0).path("formattedName").asText());
		cache(("account:" + customerNumber), account);
		return account;
	}

	/** A consumer's individual customer in Sales and Service Cloud (found by the S/4 number), in the shape of account(). */
	@SuppressWarnings("unchecked")
	private Map<String, String> individualCustomer()
	{
		final String number = consumerNumber();
		if (number == null)
		{
			throw new SscException(404, "Your customer account is still being set up. Please try again in a moment");
		}
		final Object cached = cached("individual:" + number);
		if (cached != null)
		{
			return (Map<String, String>) cached;
		}
		final JsonNode found = sscClient.get("individual-customer-service/individualCustomers?$top=1&$filter="
				+ SscCaseClient.encode("externalIds/externalId eq '" + number + "'"));
		if (!found.isArray() || found.isEmpty())
		{
			throw new SscException(404, "Your customer account (" + number + ") is not set up in Sales and Service Cloud yet");
		}
		final Map<String, String> account = new LinkedHashMap<>();
		account.put("id", found.get(0).path("id").asText());
		account.put("displayId", found.get(0).path("displayId").asText());
		account.put("name", found.get(0).path("formattedName").asText());
		cache("individual:" + number, account);
		return account;
	}

	/** "Name (login)" of the caller, on one line: the signature of what a customer writes. */
	public String signature()
	{
		final UserModel user = userService.getCurrentUser();
		final String uid = oneLine(user.getUid()).replaceAll("[()\\s]", "");
		final String name = user.getName() == null || user.getName().isBlank() ? uid : oneLine(user.getName());
		return name + " (" + uid + ")";
	}

	/** A value kept for ten minutes (case types, the processor, accounts). */
	public Object cached(final String key)
	{
		final Cached entry = cache.get(key);
		return entry != null && entry.until > System.currentTimeMillis() ? entry.value : null;
	}

	public void cache(final String key, final Object value)
	{
		cache.put(key, new Cached(value));
	}

	/** The error body the storefront reads: {"errors":[{"type":...,"message":...}]}. */
	public static ResponseEntity<Map<String, Object>> error(final int status, final String type, final String message)
	{
		final Map<String, Object> error = new LinkedHashMap<>();
		error.put("type", type);
		error.put("message", message);
		final List<Map<String, Object>> errors = new ArrayList<>();
		errors.add(error);
		final Map<String, Object> body = new LinkedHashMap<>();
		body.put("errors", errors);
		return ResponseEntity.status(status >= 400 && status < 600 ? status : 502).body(body);
	}

	private static String oneLine(final String value)
	{
		return value == null ? "" : value.replaceAll("\\s+", " ").strip();
	}

	public void setUserService(final UserService userService)
	{
		this.userService = userService;
	}

	public void setSscClient(final SscCaseClient sscClient)
	{
		this.sscClient = sscClient;
	}

	public void setBaseSiteService(final BaseSiteService baseSiteService)
	{
		this.baseSiteService = baseSiteService;
	}

	public void setFlexibleSearchService(final FlexibleSearchService flexibleSearchService)
	{
		this.flexibleSearchService = flexibleSearchService;
	}
}
