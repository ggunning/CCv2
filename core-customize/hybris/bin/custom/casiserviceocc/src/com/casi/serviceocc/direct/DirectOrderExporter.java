package com.casi.serviceocc.direct;

import com.casi.returnsocc.s4.S4ODataClient;
import com.casi.returnsocc.s4.S4ODataClient.S4Exception;
import com.casi.serviceocc.clm.LoyaltyService;
import com.fasterxml.jackson.databind.JsonNode;
import de.hybris.platform.commerceservices.enums.CustomerType;
import de.hybris.platform.core.model.order.AbstractOrderEntryModel;
import de.hybris.platform.core.model.order.OrderModel;
import de.hybris.platform.core.model.user.AddressModel;
import de.hybris.platform.core.model.user.CustomerModel;
import de.hybris.platform.servicelayer.model.ModelService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.log4j.Logger;

/**
 * CASI Direct sends its orders to SAP S/4HANA itself (API_SALES_ORDER_SRV, through the consumed destination of
 * SAP S/4HANA Order Management), right after Commerce has placed them. The order stays in Commerce, so order
 * history, the guest's order page and the guest-to-customer upgrade work as in any B2C shop.
 *
 *  - Consumer with an account and an S/4 customer number: sold-to = that customer (created first if missing).
 *  - Guest (or the account could not be set up in S/4): sold-to = the one-time customer; the buyer's name,
 *    address and email go on the order itself (sold-to/bill-to from the payment address, ship-to from the
 *    delivery address). S/4 keeps them as addresses of this order only. A consumer with an account gets the
 *    checkout's delivery address on the ship-to the same way. The name goes into OrganizationName1:
 *    S/4 ignores AddresseeFullName on create (seen on BE6, 2026-11-26).
 * Prices come from S/4's pricing (as in the B2B shop, which has S/4 pricing off in Commerce).
 * A consumer with an account gets the order's kits registered in Sales and Service Cloud (ProductRegistrationService).
 * The result is kept on the order: casiS4SalesOrder, casiS4SoldTo, casiS4ExportStatus (SENT/FAILED), casiS4ExportMessage.
 * export() can be repeated for a FAILED order (HAC: spring.getBean('casiDirectOrderExporter').export(order)).
 */
public class DirectOrderExporter
{
	private static final Logger LOG = Logger.getLogger(DirectOrderExporter.class);
	public static final String SENT = "SENT";
	public static final String FAILED = "FAILED";

	private S4ODataClient s4Client;
	private ModelService modelService;
	private ConsumerAccountService consumerAccountService;
	private ProductRegistrationService productRegistrationService;
	private LoyaltyService loyaltyService;

	/** Sends the order unless it was sent already; returns the S/4 order number or null. Never throws. */
	public String export(final OrderModel order)
	{
		if (order == null || !CasiDirect.isDirectStore(order.getStore()))
		{
			return null;
		}
		if (SENT.equals(order.getCasiS4ExportStatus()) && order.getCasiS4SalesOrder() != null)
		{
			return order.getCasiS4SalesOrder();
		}
		try
		{
			final String soldTo = soldTo(order);
			final boolean oneTime = soldTo.equals(CasiDirect.oneTimeCustomer());
			final JsonNode created = s4Client.post(CasiDirect.setting("orderDestination", "s4omOrderDestination"), "A_SalesOrder",
					payload(order, soldTo, oneTime));
			final String number = created.path("SalesOrder").asText("");
			if (number.isEmpty())
			{
				throw new S4Exception(502, "S/4 answered without a sales order number");
			}
			order.setCasiS4SalesOrder(number);
			order.setCasiS4SoldTo(soldTo);
			order.setCasiS4ExportStatus(SENT);
			order.setCasiS4ExportMessage(null);
			modelService.save(order);
			LOG.info("CASI Direct: order " + order.getCode() + " -> S/4 sales order " + number + " (sold-to " + soldTo + ")");
			if (!oneTime && productRegistrationService != null)
			{
				// the kits get serial numbers and are registered to the consumer (never throws)
				productRegistrationService.registerOrder(order);
			}
			if (!oneTime && loyaltyService != null)
			{
				// the order's loyalty points, where the shop has the feature "earn" (never throws)
				loyaltyService.orderPlaced(order);
			}
			return number;
		}
		catch (final RuntimeException e)
		{
			LOG.warn("CASI Direct: order " + order.getCode() + " not sent to S/4: " + e.getMessage());
			order.setCasiS4ExportStatus(FAILED);
			order.setCasiS4ExportMessage(CasiDirect.cut(e.getMessage(), 2000));
			modelService.save(order);
			return null;
		}
	}

	private String soldTo(final OrderModel order)
	{
		if (order.getUser() instanceof CustomerModel)
		{
			final CustomerModel customer = (CustomerModel) order.getUser();
			if (!CustomerType.GUEST.equals(customer.getType()))
			{
				final Object number = consumerAccountService.ensureAccount(customer, order.getSite()).get("customerNumber");
				if (number instanceof String && !((String) number).isEmpty())
				{
					return (String) number;
				}
			}
		}
		final String oneTime = CasiDirect.oneTimeCustomer();
		if (oneTime.isEmpty())
		{
			throw new S4Exception(500, "No one-time customer configured (casiserviceocc.direct.oneTimeCustomer)");
		}
		return oneTime;
	}

	private Map<String, Object> payload(final OrderModel order, final String soldTo, final boolean oneTime)
	{
		final Map<String, Object> body = new LinkedHashMap<>();
		body.put("SalesOrderType", CasiDirect.setting("orderType", "OR"));
		body.put("SalesOrganization", CasiDirect.salesOrganization());
		body.put("DistributionChannel", CasiDirect.distributionChannel());
		body.put("OrganizationDivision", CasiDirect.division());
		body.put("SoldToParty", soldTo);
		// The shop's order number: S/4 users and the self-service find the order by it.
		body.put("PurchaseOrderByCustomer", CasiDirect.cut(order.getCode(), 35));
		if (order.getCurrency() != null)
		{
			body.put("TransactionCurrency", order.getCurrency().getIsocode());
		}

		final String email = order.getUser() instanceof CustomerModel ? ConsumerAccountService.email((CustomerModel) order.getUser()) : "";
		final AddressModel delivery = order.getDeliveryAddress();
		final AddressModel payment = order.getPaymentAddress() != null ? order.getPaymentAddress() : delivery;
		final List<Map<String, Object>> partners = new ArrayList<>();
		if (oneTime)
		{
			if (payment == null)
			{
				throw new S4Exception(400, "A guest order needs an address for the one-time customer");
			}
			partners.add(partner("AG", soldTo, address(payment, email)));
			partners.add(partner("WE", soldTo, address(delivery != null ? delivery : payment, email)));
		}
		else if (delivery != null)
		{
			// A consumer with an account: S/4 knows them; the delivery address chosen at checkout goes on this order.
			partners.add(partner("WE", soldTo, address(delivery, email)));
		}
		if (!partners.isEmpty())
		{
			body.put("to_Partner", partners);
		}

		final List<Map<String, Object>> items = new ArrayList<>();
		for (final AbstractOrderEntryModel entry : order.getEntries())
		{
			if (entry.getProduct() == null || entry.getQuantity() == null || entry.getQuantity().longValue() <= 0)
			{
				continue;
			}
			final Map<String, Object> item = new LinkedHashMap<>();
			item.put("Material", entry.getProduct().getCode());
			item.put("RequestedQuantity", String.valueOf(entry.getQuantity()));
			items.add(item);
		}
		if (items.isEmpty())
		{
			throw new S4Exception(400, "The order has no items");
		}
		body.put("to_Item", items);
		return body;
	}

	private static Map<String, Object> partner(final String function, final String customer, final Map<String, Object> address)
	{
		final Map<String, Object> partner = new LinkedHashMap<>();
		partner.put("PartnerFunction", function);
		partner.put("Customer", customer);
		partner.put("to_Address", List.of(address));
		return partner;
	}

	/** An address of this order only (A_SalesOrderPartnerAddress). */
	private static Map<String, Object> address(final AddressModel source, final String email)
	{
		final Map<String, Object> address = new LinkedHashMap<>();
		final String name = ((source.getFirstname() == null ? "" : source.getFirstname()) + " "
				+ (source.getLastname() == null ? "" : source.getLastname())).strip();
		put(address, "OrganizationName1", name.isEmpty() ? source.getCompany() : name, 40);
		put(address, "AddresseeFullName", name, 80);
		if (!name.isEmpty())
		{
			put(address, "OrganizationName2", source.getCompany(), 40);
		}
		put(address, "StreetName", source.getStreetname() != null ? source.getStreetname() : source.getLine1(), 60);
		put(address, "HouseNumber", source.getStreetnumber() != null ? source.getStreetnumber() : source.getLine2(), 10);
		put(address, "PostalCode", source.getPostalcode(), 10);
		put(address, "CityName", source.getTown(), 40);
		if (source.getCountry() != null)
		{
			address.put("Country", source.getCountry().getIsocode());
		}
		// No Region: Commerce's region codes (DE-BW) are not S/4's (08), and German addresses need none.
		put(address, "PhoneNumber", source.getPhone1(), 30);
		final String mail = source.getEmail() != null && CasiDirect.EMAIL.matcher(source.getEmail()).matches() ? source.getEmail() : email;
		if (mail != null && CasiDirect.EMAIL.matcher(mail).matches())
		{
			address.put("EmailAddress", mail);
		}
		address.put("CorrespondenceLanguage", "EN");
		return address;
	}

	private static void put(final Map<String, Object> map, final String key, final String value, final int max)
	{
		final String text = CasiDirect.cut(value, max);
		if (!text.isEmpty())
		{
			map.put(key, text);
		}
	}

	public void setS4Client(final S4ODataClient s4Client)
	{
		this.s4Client = s4Client;
	}

	public void setModelService(final ModelService modelService)
	{
		this.modelService = modelService;
	}

	public void setConsumerAccountService(final ConsumerAccountService consumerAccountService)
	{
		this.consumerAccountService = consumerAccountService;
	}

	public void setProductRegistrationService(final ProductRegistrationService productRegistrationService)
	{
		this.productRegistrationService = productRegistrationService;
	}

	public void setLoyaltyService(final LoyaltyService loyaltyService)
	{
		this.loyaltyService = loyaltyService;
	}
}
