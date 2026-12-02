package com.casi.serviceocc.clm;

import com.casi.serviceocc.clm.ClmClient.ClmException;
import com.casi.serviceocc.clm.ClmClient.Settings;
import com.fasterxml.jackson.databind.JsonNode;
import de.hybris.platform.basecommerce.model.site.BaseSiteModel;
import de.hybris.platform.commerceservices.enums.CustomerType;
import de.hybris.platform.core.model.order.OrderModel;
import de.hybris.platform.core.model.user.CustomerModel;
import de.hybris.platform.util.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.apache.log4j.Logger;

/**
 * Loyalty for the shops, on SAP Customer Loyalty Management (CLM, through ClmClient).
 *
 * CLM has no customer master: a member IS a wallet. The wallet's customerId is the consumer's S/4 customer number
 * (Customer.customerID), the ID the shop already shares with S/4 and Sales and Service Cloud; CLM adds its own member
 * number (wallet key customerNumber), which is what members tell each other (gifting, groups).
 *
 * Sites: casiserviceocc.loyalty.sites (default casidirect). Without the destination casiLoyaltyDestination nothing
 * happens anywhere. What a shop offers is the feature list (casiserviceocc.loyalty.features, or the additional
 * property "features" of the destination, which needs no deployment):
 *   wallet     the wallet is created when a consumer registers (and after any sign-in while it is missing), with
 *              the club membership; My wallet shows status, member number, club, tier and the loyalty consents
 *   points     points balance and pending points
 *   benefits   the member's offers
 *   rewards    the rewards catalogue and exchanging points for a reward
 *   codes      promotions, and issuing a personal discount code for one
 *   gifting    giving points to another member (by member number)
 *   group      a wallet group (household): one shared balance; the owner adds and removes members
 *   giftcards  payment (stored-value) cards: claim one into the wallet, switch its digital use on and off
 *   earn       points for an order once it is in S/4: pointsPerCurrencyUnit x the order total, credited as a
 *              purchase incentive
 * Each feature also needs its counterpart configured in CLM (an enabled points scheme, rewards, promotions, a
 * payment program); until then CLM's own message is shown ("Point scheme is disabled for this club").
 */
public class LoyaltyService
{
	private static final Logger LOG = Logger.getLogger(LoyaltyService.class);
	/** An S/4 customer number, as CasiDirect.CUSTOMER_NUMBER: Commerce's own customerID, a UUID, is not one. */
	private static final Pattern CUSTOMER_ID = Pattern.compile("[0-9A-Za-z]{1,10}");
	private static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
	private static final Pattern MEMBER_NUMBER = Pattern.compile("[0-9A-Za-z\\-]{3,40}");
	private static final Pattern CARD_TOKEN = Pattern.compile("[0-9A-Za-z\\-]{6,64}");
	private static final int GROUP_MEMBERS_SHOWN = 12;

	private ClmClient client;

	/** The settings when loyalty is set up and this site takes part, else null. */
	public Settings settings(final BaseSiteModel site)
	{
		if (site == null || !Arrays.asList(Config.getString("casiserviceocc.loyalty.sites", "casidirect").split("\\s*,\\s*"))
				.contains(site.getUid()))
		{
			return null;
		}
		return client.settings();
	}

	// ------------------------------------------------------------------------------------------- registration

	/**
	 * The step of ConsumerAccountService: makes sure the consumer with this S/4 number has a wallet and is in the
	 * club. Returns what was done, in words, or null when loyalty is off for the site. Throws ClmException.
	 */
	public String ensureWallet(final CustomerModel customer, final BaseSiteModel site, final String number)
	{
		final Settings settings = settings(site);
		if (settings == null || !settings.has("wallet") || number == null || !CUSTOMER_ID.matcher(number).matches())
		{
			return null;
		}
		return ensureWallet(settings, number);
	}

	private String ensureWallet(final Settings settings, final String id)
	{
		JsonNode wallet = wallet(settings, id);
		final boolean created = wallet == null;
		if (created)
		{
			final List<Map<String, Object>> consents = new ArrayList<>();
			for (final String consent : settings.getRegistrationConsents())
			{
				consents.add(consent(consent, true));
			}
			final Map<String, Object> body = new LinkedHashMap<>();
			body.put("customerId", id);
			body.put("regionId", settings.getRegionId());
			body.put("consents", consents);
			wallet = client.post(settings, ClmClient.WALLET, "wallets", body);
		}
		boolean joined = false;
		final String club = settings.getClubId();
		if (!club.isEmpty() && !inClub(settings, id, club))
		{
			client.post(settings, ClmClient.WALLET, "wallets/" + ClmClient.encode(id) + "/clubs/" + club, Map.of("attributes", Map.of()));
			joined = true;
		}
		final String member = key(wallet, "customerNumber");
		return "Wallet " + (member.isEmpty() ? id : member) + (created ? " created" : " found") + (joined ? ", club joined" : "");
	}

	private boolean inClub(final Settings settings, final String id, final String club)
	{
		for (final JsonNode membership : client.get(settings, ClmClient.WALLET, "wallets/" + ClmClient.encode(id) + "/clubs").path("clubs"))
		{
			if (club.equals(membership.path("id").asText()))
			{
				return true;
			}
		}
		return false;
	}

	/** The complete wallet (back-office view: keys, consents, clubs, cards, segments, group) or null. */
	private JsonNode wallet(final Settings settings, final String id)
	{
		try
		{
			return client.get(settings, ClmClient.BACKEND, "wallets/" + ClmClient.encode(id));
		}
		catch (final ClmException e)
		{
			if (e.getStatus() == 404)
			{
				return null;
			}
			throw e;
		}
	}

	// ------------------------------------------------------------------------------------------------ My wallet

	/**
	 * Everything My wallet shows, limited to the shop's features. A part CLM cannot answer becomes a note instead of
	 * failing the page. {available:false} when loyalty is off for the site.
	 */
	public Map<String, Object> overview(final CustomerModel customer, final BaseSiteModel site)
	{
		final Map<String, Object> result = new LinkedHashMap<>();
		final Settings settings = settings(site);
		result.put("available", settings != null && settings.has("wallet"));
		if (settings == null || !settings.has("wallet"))
		{
			return result;
		}
		result.put("features", settings.getFeatures());
		final String id = customerId(customer, false);
		final JsonNode wallet = id == null ? null : wallet(settings, id);
		result.put("member", wallet != null);
		if (wallet == null)
		{
			result.put("pending", id == null);
			return result;
		}
		final List<String> notes = new ArrayList<>();
		result.put("memberNumber", key(wallet, "customerNumber"));
		result.put("status", wallet.path("status").asText());
		result.put("consents", consents(wallet));
		result.put("segments", names(wallet.path("segments")));
		result.put("club", club(settings, wallet, notes));

		final List<Map<String, Object>> giftCards = new ArrayList<>();
		if (settings.has("points") || settings.has("giftcards"))
		{
			try
			{
				cards(settings, id, result, giftCards);
			}
			catch (final ClmException e)
			{
				notes.add("Cards: " + e.getMessage());
			}
		}
		if (settings.has("giftcards"))
		{
			result.put("giftCards", giftCards);
		}
		if (settings.has("benefits"))
		{
			result.put("benefits", rows(settings, ClmClient.WALLET, "wallets/" + ClmClient.encode(id) + "/benefits", "Benefits", notes,
					"offerId", "name", "description", "validFrom", "validUntil"));
		}
		if (settings.has("rewards"))
		{
			result.put("rewards", rewards(settings, notes));
		}
		if (settings.has("codes"))
		{
			result.put("promotions", rows(settings, ClmClient.DATA, "promotions?brandId=" + ClmClient.encode(settings.getBrandId()),
					"Promotions", notes, "id", "name", "description", "type", "status"));
		}
		if (settings.has("group"))
		{
			try
			{
				result.put("group", group(settings, id, wallet.path("walletGroupId").asText("")));
			}
			catch (final ClmException e)
			{
				notes.add("Group: " + e.getMessage());
			}
		}
		result.put("notes", notes);
		return result;
	}

	private Map<String, Object> club(final Settings settings, final JsonNode wallet, final List<String> notes)
	{
		final Map<String, Object> club = new LinkedHashMap<>();
		final String id = settings.getClubId();
		club.put("id", id);
		JsonNode membership = null;
		for (final JsonNode candidate : wallet.path("clubs"))
		{
			if (id.equals(candidate.path("id").asText()))
			{
				membership = candidate;
			}
		}
		club.put("member", membership != null);
		if (membership != null)
		{
			club.put("tier", membership.path("membershipTier").path("tier").path("name").asText(null));
		}
		try
		{
			for (final JsonNode definition : client.get(settings, ClmClient.WALLET, "clubs").path("clubs"))
			{
				if (id.equals(definition.path("id").asText()))
				{
					club.put("name", definition.path("name").asText());
					club.put("tiers", names(definition.path("tiers")));
				}
			}
		}
		catch (final ClmException e)
		{
			notes.add("Club: " + e.getMessage());
		}
		return club;
	}

	/** Points cards -> result.points of the shop's club; cards with a token are payment (gift) cards. */
	private void cards(final Settings settings, final String id, final Map<String, Object> result,
			final List<Map<String, Object>> giftCards)
	{
		for (final JsonNode card : client.get(settings, ClmClient.WALLET, "wallets/" + ClmClient.encode(id) + "/cards").path("results"))
		{
			final String token = card.path("token").asText("");
			if (!token.isEmpty())
			{
				final Map<String, Object> gift = new LinkedHashMap<>();
				gift.put("token", token);
				gift.put("status", card.path("status").asText());
				gift.put("digital", card.path("digitalStatus").asText());
				gift.put("balance", card.path("balanceMoney").path("amount").isMissingNode() ? card.path("balance").asText(null)
						: card.path("balanceMoney").path("amount").asText());
				gift.put("currency", card.path("balanceMoney").path("currency").asText(card.path("currency").asText("")));
				gift.put("expiresAt", card.path("expiresAt").asText(null));
				giftCards.add(gift);
			}
			else if (settings.has("points") && settings.getClubId().equals(card.path("clubId").asText(settings.getClubId())))
			{
				final Map<String, Object> points = new LinkedHashMap<>();
				points.put("balance", card.path("pointsBalance").asText("0"));
				points.put("pending", card.path("pendingAmount").asText("0"));
				result.put("points", points);
			}
		}
		if (settings.has("points") && !result.containsKey("points"))
		{
			result.put("points", Map.of("balance", "0", "pending", "0"));
		}
	}

	private List<Map<String, Object>> rewards(final Settings settings, final List<String> notes)
	{
		final List<Map<String, Object>> rewards = new ArrayList<>();
		try
		{
			for (final JsonNode reward : client.get(settings, ClmClient.DATA, "rewards?brandId=" + ClmClient.encode(settings.getBrandId()))
					.path("results"))
			{
				final Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", reward.path("id").asText());
				row.put("name", reward.path("name").asText());
				row.put("description", reward.path("description").asText(""));
				row.put("cost", reward.path("offer").path("cost").asText(null));
				rewards.add(row);
			}
		}
		catch (final ClmException e)
		{
			notes.add("Rewards: " + e.getMessage());
		}
		return rewards;
	}

	private Map<String, Object> group(final Settings settings, final String id, final String groupId)
	{
		if (groupId.isEmpty() || "null".equals(groupId))
		{
			return null;
		}
		final JsonNode group = client.get(settings, ClmClient.WALLET, "walletGroups/" + ClmClient.encode(groupId));
		final Map<String, Object> result = new LinkedHashMap<>();
		result.put("name", group.path("name").asText());
		result.put("owner", id.equals(group.path("ownerCustomerId").asText()));
		result.put("points", group.path("balance").path("points").asText("0"));
		final List<Map<String, Object>> members = new ArrayList<>();
		int shown = 0;
		for (final JsonNode member : group.path("wallets"))
		{
			if (shown++ >= GROUP_MEMBERS_SHOWN)
			{
				break;
			}
			final String memberId = member.path("customerId").asText();
			final JsonNode wallet = memberId.equals(id) ? null : wallet(settings, memberId);
			final Map<String, Object> row = new LinkedHashMap<>();
			// other members are shown by their member number only, never by their customer ID
			row.put("memberNumber", wallet == null ? "" : key(wallet, "customerNumber"));
			row.put("you", memberId.equals(id));
			row.put("owner", memberId.equals(group.path("ownerCustomerId").asText()));
			members.add(row);
		}
		result.put("members", members);
		result.put("size", group.path("wallets").size());
		return result;
	}

	// --------------------------------------------------------------------------------------------- what a member does

	/** Creates the wallet and the club membership for a customer who has none yet (registered before loyalty). */
	public String join(final CustomerModel customer, final BaseSiteModel site)
	{
		return ensureWallet(require(site, "wallet"), customerId(customer, true));
	}

	/** Grants or withdraws the wallet's consents; ids the wallet does not have are ignored. */
	public void consents(final CustomerModel customer, final BaseSiteModel site, final Map<String, Object> wanted)
	{
		final Settings settings = require(site, "wallet");
		final String id = customerId(customer, true);
		final List<Map<String, Object>> consents = new ArrayList<>();
		for (final JsonNode consent : member(settings, id).path("consents"))
		{
			final Object value = wanted.get(consent.path("id").asText());
			if (value instanceof Boolean)
			{
				consents.add(consent(consent.path("id").asText(), (Boolean) value));
			}
		}
		if (!consents.isEmpty())
		{
			client.call(settings, "PATCH", ClmClient.WALLET, "wallets/" + ClmClient.encode(id), Map.of("consents", consents));
		}
	}

	public void exchange(final CustomerModel customer, final BaseSiteModel site, final String offerId)
	{
		final Settings settings = require(site, "rewards");
		client.post(settings, ClmClient.WALLET, "wallets/" + ClmClient.encode(customerId(customer, true)) + "/cards/exchangePoints",
				Map.of("offerId", uuid(offerId, "Choose a reward")));
	}

	/** {code, status} of a new personal discount code for the promotion. */
	public Map<String, Object> issueCode(final CustomerModel customer, final BaseSiteModel site, final String promotionId)
	{
		final Settings settings = require(site, "codes");
		final JsonNode issued = client.post(settings, ClmClient.WALLET, "wallets/" + ClmClient.encode(customerId(customer, true))
				+ "/benefits/promotions/" + uuid(promotionId, "Choose a promotion") + "/personalizedDiscountCodes", null);
		final Map<String, Object> result = new LinkedHashMap<>();
		result.put("code", issued.path("code").asText());
		result.put("status", issued.path("status").asText());
		return result;
	}

	public void gift(final CustomerModel customer, final BaseSiteModel site, final String memberNumber, final double points,
			final String reason)
	{
		final Settings settings = require(site, "gifting");
		final String id = customerId(customer, true);
		if (points <= 0 || points > 1_000_000 || Double.isNaN(points))
		{
			throw new ClmException(400, "Enter how many points to give");
		}
		final String receiver = customerIdOf(settings, memberNumber);
		if (receiver.equals(id))
		{
			throw new ClmException(400, "That is your own member number");
		}
		final Map<String, Object> body = new LinkedHashMap<>();
		body.put("toCustomerId", receiver);
		body.put("pointsAmount", points);
		final String text = reason == null ? "" : reason.replaceAll("\\p{Cntrl}", " ").strip();
		if (!text.isEmpty())
		{
			body.put("reason", text.substring(0, Math.min(200, text.length())));
		}
		client.post(settings, ClmClient.WALLET, "wallets/" + ClmClient.encode(id) + "/cards/giftPoints", body);
	}

	public void createGroup(final CustomerModel customer, final BaseSiteModel site, final String name)
	{
		final Settings settings = require(site, "group");
		final String id = customerId(customer, true);
		final String text = name == null ? "" : name.replaceAll("\\p{Cntrl}", " ").strip();
		if (text.isEmpty() || text.length() > 60)
		{
			throw new ClmException(400, "Give the group a name of up to 60 characters");
		}
		if (!groupId(member(settings, id)).isEmpty())
		{
			throw new ClmException(409, "You are in a group already");
		}
		final Map<String, Object> body = new LinkedHashMap<>();
		body.put("ownerCustomerId", id);
		body.put("name", text);
		client.post(settings, ClmClient.WALLET, "walletGroups", body);
	}

	/** The owner adds a member by member number. */
	public void addToGroup(final CustomerModel customer, final BaseSiteModel site, final String memberNumber)
	{
		final Settings settings = require(site, "group");
		final String group = ownedGroup(settings, customerId(customer, true));
		client.call(settings, "PUT", ClmClient.WALLET, "walletGroups/" + group + "/wallets/"
				+ ClmClient.encode(customerIdOf(settings, memberNumber)), null);
	}

	/** The owner removes a member by member number. */
	public void removeFromGroup(final CustomerModel customer, final BaseSiteModel site, final String memberNumber)
	{
		final Settings settings = require(site, "group");
		final String id = customerId(customer, true);
		final String group = ownedGroup(settings, id);
		final String other = customerIdOf(settings, memberNumber);
		if (other.equals(id))
		{
			throw new ClmException(400, "The owner cannot be removed: delete the group instead");
		}
		client.call(settings, "DELETE", ClmClient.WALLET, "walletGroups/" + group + "/wallets/" + ClmClient.encode(other), null);
	}

	/** The owner deletes the group; any other member leaves it. */
	public void leaveGroup(final CustomerModel customer, final BaseSiteModel site)
	{
		final Settings settings = require(site, "group");
		final String id = customerId(customer, true);
		final String group = groupId(member(settings, id));
		if (group.isEmpty())
		{
			throw new ClmException(409, "You are not in a group");
		}
		final boolean owner = id.equals(client.get(settings, ClmClient.WALLET, "walletGroups/" + group).path("ownerCustomerId").asText());
		client.call(settings, "DELETE", ClmClient.WALLET, "walletGroups/" + group + (owner ? "" : "/wallets/" + ClmClient.encode(id)), null);
	}

	/** Puts a payment (gift) card the customer holds into their wallet. */
	public void claimCard(final CustomerModel customer, final BaseSiteModel site, final String token)
	{
		final Settings settings = require(site, "giftcards");
		client.post(settings, ClmClient.WALLET, "wallets/" + ClmClient.encode(customerId(customer, true)) + "/cards/"
				+ cardToken(token) + "/claim", Map.of("location", location(settings)));
	}

	/** Switches the digital use of one of the customer's own cards on or off. */
	public void digitalUse(final CustomerModel customer, final BaseSiteModel site, final String token, final boolean on)
	{
		final Settings settings = require(site, "giftcards");
		final String wanted = cardToken(token);
		boolean own = false;
		for (final JsonNode card : client.get(settings, ClmClient.WALLET, "wallets/" + ClmClient.encode(customerId(customer, true)) + "/cards")
				.path("results"))
		{
			own |= wanted.equals(card.path("token").asText());
		}
		if (!own)
		{
			throw new ClmException(404, "That card is not in your wallet");
		}
		client.call(settings, "PUT", ClmClient.WALLET, "paymentCards/" + wanted + "/digitalUse", Map.of("digitalUse", on));
	}

	// ------------------------------------------------------------------------------------------------------ orders

	/**
	 * Credits the points of an order (feature earn), after the order reached S/4. Never throws; returns what
	 * happened, or null when there was nothing to do. The order code is the reference, so CLM sees each order once.
	 */
	public String orderPlaced(final OrderModel order)
	{
		try
		{
			final Settings settings = order == null ? null : settings(order.getSite());
			if (settings == null || !settings.has("earn") || !(order.getUser() instanceof CustomerModel))
			{
				return null;
			}
			final CustomerModel customer = (CustomerModel) order.getUser();
			final String id = customerId(customer, false);
			if (id == null || CustomerType.GUEST.equals(customer.getType()))
			{
				return null;
			}
			final double total = order.getTotalPrice() == null ? 0 : order.getTotalPrice();
			final long points = (long) Math.floor(total * Config.getDouble("casiserviceocc.loyalty.pointsPerCurrencyUnit", 1.0));
			if (points <= 0)
			{
				return null;
			}
			final Map<String, Object> body = new LinkedHashMap<>(location(settings));
			body.put("orderId", order.getCode());
			body.put("reference", order.getCode());
			body.put("clubId", settings.getClubId());
			body.put("pointsAmount", points);
			client.post(settings, ClmClient.BACKEND, "wallets/" + ClmClient.encode(id) + "/pointsCards/purchaseIncentives", body);
			LOG.info("Loyalty: " + points + " points for order " + order.getCode() + " (wallet " + id + ")");
			return points + " points credited";
		}
		catch (final RuntimeException e)
		{
			LOG.warn("Loyalty: no points for order " + order.getCode() + ": " + e.getMessage());
			return "No points: " + e.getMessage();
		}
	}

	// ----------------------------------------------------------------------------------------------------- helpers

	private Settings require(final BaseSiteModel site, final String feature)
	{
		final Settings settings = settings(site);
		if (settings == null || !settings.has("wallet") || !settings.has(feature))
		{
			throw new ClmException(403, "This is not available in this shop");
		}
		return settings;
	}

	/** The wallet's customerId = the S/4 customer number; null (or 409 when required) while the account is not set up. */
	private static String customerId(final CustomerModel customer, final boolean required)
	{
		final String number = customer == null ? null : customer.getCustomerID();
		if (number != null && CUSTOMER_ID.matcher(number).matches())
		{
			return number;
		}
		if (required)
		{
			throw new ClmException(409, "Your account is still being set up: try again in a moment");
		}
		return null;
	}

	private JsonNode member(final Settings settings, final String id)
	{
		final JsonNode wallet = wallet(settings, id);
		if (wallet == null)
		{
			throw new ClmException(409, "Join the loyalty program first");
		}
		return wallet;
	}

	/** The customer ID behind a member number (wallet key customerNumber); 404 in the member's own words. */
	private String customerIdOf(final Settings settings, final String memberNumber)
	{
		final String number = memberNumber == null ? "" : memberNumber.strip();
		if (!MEMBER_NUMBER.matcher(number).matches())
		{
			throw new ClmException(400, "Enter a member number");
		}
		for (final JsonNode wallet : client.post(settings, ClmClient.BACKEND, "wallets/search", Map.of("walletKeyValue", number))
				.path("results"))
		{
			if (number.equals(key(wallet, "customerNumber")) && !key(wallet, "customerId").isEmpty())
			{
				return key(wallet, "customerId");
			}
		}
		throw new ClmException(404, "No member has the number " + number);
	}

	private String ownedGroup(final Settings settings, final String id)
	{
		final String group = groupId(member(settings, id));
		if (group.isEmpty()
				|| !id.equals(client.get(settings, ClmClient.WALLET, "walletGroups/" + group).path("ownerCustomerId").asText()))
		{
			throw new ClmException(403, "Only the owner of a group can change its members");
		}
		return group;
	}

	private static String groupId(final JsonNode wallet)
	{
		final String group = wallet.path("walletGroupId").asText("");
		return UUID.matcher(group).matches() ? group : "";
	}

	private static Map<String, Object> location(final Settings settings)
	{
		final Map<String, Object> location = new LinkedHashMap<>();
		location.put("brandId", settings.getBrandId());
		location.put("storeId", settings.getStoreId());
		return location;
	}

	private static String uuid(final String value, final String message)
	{
		if (value == null || !UUID.matcher(value).matches())
		{
			throw new ClmException(400, message);
		}
		return value;
	}

	private static String cardToken(final String token)
	{
		final String plain = token == null ? "" : token.replaceAll("\\s", "");
		if (!CARD_TOKEN.matcher(plain).matches())
		{
			throw new ClmException(400, "Enter the number on the card");
		}
		return plain;
	}

	private static String key(final JsonNode wallet, final String name)
	{
		for (final JsonNode key : wallet.path("keys"))
		{
			if (name.equals(key.path("key").asText()) && !"INACTIVE".equals(key.path("status").asText()))
			{
				return key.path("value").asText("");
			}
		}
		return "";
	}

	private static Map<String, Object> consent(final String id, final boolean granted)
	{
		final Map<String, Object> consent = new LinkedHashMap<>();
		consent.put("id", id);
		consent.put("granted", granted);
		return consent;
	}

	private static List<Map<String, Object>> consents(final JsonNode wallet)
	{
		final List<Map<String, Object>> consents = new ArrayList<>();
		for (final JsonNode consent : wallet.path("consents"))
		{
			consents.add(consent(consent.path("id").asText(), consent.path("granted").asBoolean(false)));
		}
		return consents;
	}

	private static List<String> names(final JsonNode rows)
	{
		final List<String> names = new ArrayList<>();
		for (final JsonNode row : rows)
		{
			names.add(row.path("name").asText());
		}
		return names;
	}

	/** GET {path}.results as rows with just these fields; a failure becomes a note. */
	private List<Map<String, Object>> rows(final Settings settings, final String service, final String path, final String label,
			final List<String> notes, final String... fields)
	{
		final List<Map<String, Object>> rows = new ArrayList<>();
		try
		{
			for (final JsonNode item : client.get(settings, service, path).path("results"))
			{
				final Map<String, Object> row = new LinkedHashMap<>();
				for (final String field : fields)
				{
					row.put(field, item.path(field).asText(null));
				}
				rows.add(row);
			}
		}
		catch (final ClmException e)
		{
			notes.add(label + ": " + e.getMessage());
		}
		return rows;
	}

	public void setClient(final ClmClient client)
	{
		this.client = client;
	}
}
