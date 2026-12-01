package com.casi.serviceocc.ec;

import com.casi.serviceocc.direct.CasiDirect;
import com.casi.serviceocc.direct.ConsumerAccountService;
import com.casi.serviceocc.ec.EngagementCloudClient.Settings;
import de.hybris.platform.core.model.order.AbstractOrderEntryModel;
import de.hybris.platform.core.model.order.AbstractOrderModel;
import de.hybris.platform.core.model.order.CartModel;
import de.hybris.platform.core.model.order.OrderModel;
import de.hybris.platform.core.model.user.CustomerModel;
import de.hybris.platform.core.model.user.UserModel;
import de.hybris.platform.servicelayer.search.FlexibleSearchQuery;
import de.hybris.platform.servicelayer.search.FlexibleSearchService;
import de.hybris.platform.util.Config;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.apache.log4j.Logger;

/**
 * CASI Direct -> SAP Engagement Cloud: what shoppers do, as engagement events of the integration "CASI Direct".
 *   casi_order_placed     an order was placed (DirectSubmitOrderListener)
 *   casi_cart_abandoned   a cart with a known email address was not touched for casiserviceocc.ec.cartAbandonSeconds
 *                         (AbandonedCartJob every minute; the cart page's timer asks for it as soon as the time is up)
 *   casi_cart_updated, casi_product_viewed, casi_category_viewed, casi_search
 *                         reported by the storefront for signed-in shoppers (EngagementController)
 * Every event carries event_id (Engagement Cloud drops repeats of the same id), occurred_at, site and
 * customer.email; the contact is created first when it is missing, without an opt-in.
 * Sending happens on one background thread and never fails the shopper's request: problems are logged.
 * Only the sites in casiserviceocc.direct.sites; without the destination casiEngagementCloudDestination nothing is sent.
 */
public class EngagementEvents
{
	private static final Logger LOG = Logger.getLogger(EngagementEvents.class);
	public static final String ORDER_PLACED = "casi_order_placed";
	public static final String CART_ABANDONED = "casi_cart_abandoned";
	/** What the storefront may report: its name -> the event type. */
	private static final Map<String, String> TRACKED = Map.of("cart_updated", "casi_cart_updated", "product_viewed",
			"casi_product_viewed", "category_viewed", "casi_category_viewed", "search", "casi_search");
	private static final long CLOCK_MARGIN_MILLIS = 5000L;
	private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
			.withZone(ZoneOffset.UTC);

	private final ThreadPoolExecutor sender = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
			new LinkedBlockingQueue<>(500), runnable -> {
				final Thread thread = new Thread(runnable, "casi-engagement-events");
				thread.setDaemon(true);
				return thread;
			}, new ThreadPoolExecutor.DiscardOldestPolicy());
	/** cart code -> what was sent for it (this node only; Engagement Cloud drops repeats from other nodes). */
	private final Map<String, Sent> sentCarts = new ConcurrentHashMap<>();

	private EngagementCloudClient client;
	private FlexibleSearchService flexibleSearchService;

	private static final class Sent
	{
		final long cartModified;
		volatile long sentAt;
		volatile String error;

		Sent(final long cartModified)
		{
			this.cartModified = cartModified;
		}
	}

	public static int abandonSeconds()
	{
		return Math.max(10, Config.getInt("casiserviceocc.ec.cartAbandonSeconds", 60));
	}

	/** The settings when events are switched on and the destination is complete, else null. */
	private Settings settings()
	{
		if (!Config.getBoolean("casiserviceocc.ec.enabled", true))
		{
			return null;
		}
		try
		{
			return client.settings();
		}
		catch (final RuntimeException e)
		{
			LOG.warn("CASI engagement events: destination not readable", e);
			return null;
		}
	}

	// ------------------------------------------------------------------ order placed

	public void orderPlaced(final OrderModel order)
	{
		final Settings settings = settings();
		final String email = email(order.getUser());
		if (settings == null || email == null)
		{
			return;
		}
		final Map<String, Object> event = event("order-" + order.getCode(), order.getCreationtime(), siteOf(order), email);
		event.put("order", document(order));
		send(settings, ORDER_PLACED, event, order.getUser(), null);
	}

	// ------------------------------------------------------------------ abandoned carts

	/**
	 * The cart's abandonment clock for the storefront's timer. When the time is up and nothing was sent for this
	 * state of the cart yet, the event is sent now (the job would do it within the next minute anyway).
	 */
	public Map<String, Object> cartState(final CartModel cart)
	{
		final int threshold = abandonSeconds();
		final long modified = modified(cart);
		final long now = System.currentTimeMillis();
		final String email = email(cart.getUser());
		final boolean hasEntries = cart.getEntries() != null && !cart.getEntries().isEmpty();
		final Map<String, Object> state = new LinkedHashMap<>();
		state.put("show", Config.getBoolean("casiserviceocc.ec.cartTimer", true));
		state.put("thresholdSeconds", threshold);
		state.put("lastModified", TIMESTAMP.format(Instant.ofEpochMilli(modified)));
		state.put("serverTime", TIMESTAMP.format(Instant.ofEpochMilli(now)));
		state.put("idleSeconds", Math.max(0, (now - modified) / 1000));
		if (settings() == null)
		{
			return status(state, "OFF", "Engagement Cloud is not connected in this environment");
		}
		if (email == null)
		{
			return status(state, "ANONYMOUS", "Sign in (or enter your email at checkout) so this cart can be followed up");
		}
		if (!hasEntries)
		{
			return status(state, "EMPTY", "The cart is empty");
		}
		Sent sent = sentCarts.get(cart.getCode());
		if ((sent == null || sent.cartModified != modified) && now - modified >= threshold * 1000L)
		{
			cartAbandoned(cart);
			sent = sentCarts.get(cart.getCode());
		}
		if (sent == null || sent.cartModified != modified)
		{
			return status(state, "WAITING", null);
		}
		if (sent.error != null)
		{
			return status(state, "FAILED", sent.error);
		}
		if (sent.sentAt == 0)
		{
			return status(state, "SENDING", null);
		}
		state.put("sentAt", TIMESTAMP.format(Instant.ofEpochMilli(sent.sentAt)));
		return status(state, "SENT", null);
	}

	private static Map<String, Object> status(final Map<String, Object> state, final String status, final String message)
	{
		state.put("status", status);
		if (message != null)
		{
			state.put("message", message);
		}
		return state;
	}

	/** Sends "cart abandoned" for this state of the cart, once. Returns true when it was queued now. */
	public boolean cartAbandoned(final CartModel cart)
	{
		final Settings settings = settings();
		final String email = email(cart.getUser());
		if (settings == null || email == null || cart.getEntries() == null || cart.getEntries().isEmpty())
		{
			return false;
		}
		final long modified = modified(cart);
		final Sent previous = sentCarts.get(cart.getCode());
		if (previous != null && previous.cartModified == modified && previous.error == null)
		{
			return false;
		}
		final Sent sent = new Sent(modified);
		if (sentCarts.size() > 5000)
		{
			sentCarts.clear();
		}
		sentCarts.put(cart.getCode(), sent);
		// the same cart state always gets the same id, so a second node or a restart cannot double it
		final Map<String, Object> event = event("cart-" + cart.getCode() + "-" + modified, new Date(), siteOf(cart), email);
		final Map<String, Object> document = document(cart);
		document.put("last_modified", TIMESTAMP.format(Instant.ofEpochMilli(modified)));
		document.put("idle_seconds", Math.max(0, (System.currentTimeMillis() - modified) / 1000));
		event.put("cart", document);
		send(settings, CART_ABANDONED, event, cart.getUser(), sent);
		return true;
	}

	/** Carts of the CASI Direct sites that have been idle for the threshold (and not longer than the window). */
	public List<CartModel> idleCarts()
	{
		final long now = System.currentTimeMillis();
		final long window = Math.max(5, Config.getInt("casiserviceocc.ec.cartAbandonWindowMinutes", 60)) * 60_000L;
		final Set<String> sites = Arrays.stream(Config.getString("casiserviceocc.direct.sites", "casidirect").split(","))
				.map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
		final FlexibleSearchQuery query = new FlexibleSearchQuery(
				"SELECT {c.pk} FROM {Cart AS c JOIN BaseSite AS s ON {c.site} = {s.pk}} WHERE {s.uid} IN (?sites) "
						+ "AND {c.modifiedtime} >= ?from AND {c.modifiedtime} <= ?to ORDER BY {c.modifiedtime}");
		query.addQueryParameter("sites", sites);
		query.addQueryParameter("from", new Date(now - window));
		query.addQueryParameter("to", new Date(now - abandonSeconds() * 1000L));
		return flexibleSearchService.<CartModel> search(query).getResult();
	}

	// ------------------------------------------------------------------ what the storefront reports

	/** Returns false when the kind of event is unknown. Anonymous visitors are ignored (no contact to attach to). */
	public boolean track(final UserModel user, final String site, final String kind, final Map<String, Object> data)
	{
		final String eventType = TRACKED.get(kind);
		if (eventType == null)
		{
			return false;
		}
		final Settings settings = settings();
		final String email = email(user);
		if (settings == null || email == null)
		{
			return true;
		}
		final Map<String, Object> event = event(UUID.randomUUID().toString(), new Date(), site, email);
		event.put(kind.substring(0, kind.indexOf('_') < 0 ? kind.length() : kind.indexOf('_')), clean(data));
		send(settings, eventType, event, user, null);
		return true;
	}

	/** Only short texts and numbers get through, at most twelve of them. */
	private static Map<String, Object> clean(final Map<String, Object> data)
	{
		final Map<String, Object> clean = new LinkedHashMap<>();
		if (data != null)
		{
			for (final Map.Entry<String, Object> entry : data.entrySet())
			{
				final Object value = entry.getValue();
				if (clean.size() < 12 && entry.getKey().matches("[A-Za-z_]{1,30}"))
				{
					if (value instanceof Number || value instanceof Boolean)
					{
						clean.put(entry.getKey(), value);
					}
					else if (value instanceof String)
					{
						clean.put(entry.getKey(), CasiDirect.cut((String) value, 200));
					}
				}
			}
		}
		return clean;
	}

	// ------------------------------------------------------------------ helpers

	private void send(final Settings settings, final String eventType, final Map<String, Object> event, final UserModel user,
			final Sent sent)
	{
		final String email = String.valueOf(((Map<?, ?>) event.get("customer")).get("email"));
		final String[] name = name(user);
		sender.execute(() -> {
			try
			{
				client.ensureContact(settings, email, name[0], name[1]);
				client.sendEvent(settings, eventType, event);
				if (sent != null)
				{
					sent.sentAt = System.currentTimeMillis();
				}
			}
			catch (final RuntimeException e)
			{
				if (sent != null)
				{
					sent.error = e.getMessage();
				}
				LOG.warn("CASI engagement event " + eventType + " " + event.get("event_id") + " not sent: " + e.getMessage());
			}
		});
	}

	private static Map<String, Object> event(final String id, final Date when, final String site, final String email)
	{
		final Map<String, Object> event = new LinkedHashMap<>();
		event.put("event_id", id);
		// Engagement Cloud refuses a time that is in the future by its own clock, even by a fraction of a second
		final long latest = System.currentTimeMillis() - CLOCK_MARGIN_MILLIS;
		event.put("occurred_at", TIMESTAMP.format(Instant.ofEpochMilli(when == null ? latest : Math.min(when.getTime(), latest))));
		event.put("site", site);
		event.put("customer", Map.of("email", email));
		return event;
	}

	/** Code, totals and entries of a cart or an order. */
	private static Map<String, Object> document(final AbstractOrderModel order)
	{
		final List<Map<String, Object>> entries = new ArrayList<>();
		for (final AbstractOrderEntryModel entry : order.getEntries())
		{
			final Map<String, Object> line = new LinkedHashMap<>();
			line.put("product", entry.getProduct() == null ? null : entry.getProduct().getCode());
			line.put("name", productName(entry));
			line.put("quantity", entry.getQuantity());
			line.put("price", entry.getBasePrice());
			line.put("total", entry.getTotalPrice());
			entries.add(line);
		}
		final Map<String, Object> document = new LinkedHashMap<>();
		document.put("code", order.getCode());
		document.put("total", order.getTotalPrice());
		document.put("currency", order.getCurrency() == null ? null : order.getCurrency().getIsocode());
		document.put("item_count", entries.size());
		document.put("entries", entries);
		return document;
	}

	private static String productName(final AbstractOrderEntryModel entry)
	{
		try
		{
			return entry.getProduct() == null ? null : entry.getProduct().getName();
		}
		catch (final RuntimeException e)
		{
			return null; // no language in this session
		}
	}

	private static long modified(final CartModel cart)
	{
		final Date date = cart.getModifiedtime() != null ? cart.getModifiedtime() : cart.getCreationtime();
		return date == null ? System.currentTimeMillis() : date.getTime();
	}

	private static String siteOf(final AbstractOrderModel order)
	{
		return order.getSite() == null ? null : order.getSite().getUid();
	}

	/** The shopper's email address (guests: the one they entered), or null for anonymous visitors. */
	static String email(final UserModel user)
	{
		if (!(user instanceof CustomerModel))
		{
			return null;
		}
		final String email = ConsumerAccountService.email((CustomerModel) user);
		return CasiDirect.EMAIL.matcher(email).matches() ? email : null;
	}

	private static String[] name(final UserModel user)
	{
		final String full = user == null || user.getName() == null ? "" : user.getName().strip();
		final int space = full.indexOf(' ');
		return space < 0 ? new String[] { full, "" } : new String[] { full.substring(0, space), full.substring(space + 1).strip() };
	}

	public void setClient(final EngagementCloudClient client)
	{
		this.client = client;
	}

	public void setFlexibleSearchService(final FlexibleSearchService flexibleSearchService)
	{
		this.flexibleSearchService = flexibleSearchService;
	}
}
