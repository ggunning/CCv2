package com.casi.serviceocc.direct;

import com.casi.returnsocc.s4.S4ODataClient;
import com.casi.returnsocc.s4.S4ODataClient.S4Exception;
import com.casi.serviceocc.clm.ClmClient.ClmException;
import com.casi.serviceocc.clm.LoyaltyService;
import com.casi.serviceocc.ssc.SscCaseClient;
import com.casi.serviceocc.ssc.SscCaseClient.SscException;
import com.fasterxml.jackson.databind.JsonNode;
import de.hybris.platform.basecommerce.model.site.BaseSiteModel;
import de.hybris.platform.commerceservices.enums.CustomerType;
import de.hybris.platform.commerceservices.strategies.CustomerNameStrategy;
import de.hybris.platform.core.model.user.AddressModel;
import de.hybris.platform.core.model.user.CustomerModel;
import de.hybris.platform.servicelayer.model.ModelService;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.apache.log4j.Logger;

/**
 * CASI Direct: a consumer with an account (registered, or a guest who kept their account after checkout) becomes
 *  1. a business partner in SAP S/4HANA: a person with the customer roles FLCU00/FLCU01, whose sales-area data
 *     (currency, payment terms, Incoterms, shipping condition, tax classification) is copied from the reference
 *     customer, without blocks: consumers pay at checkout, nobody approves them;
 *  2. an individual customer in SAP Sales and Service Cloud, with the S/4 numbers as external IDs;
 *  3. the owner of a newsletter subscription with the same email address, which becomes their consent;
 *  4. a member of the loyalty program: a wallet in SAP Customer Loyalty Management whose customer ID is the S/4
 *     number, and the club membership (LoyaltyService; only where loyalty is set up for the site).
 * The S/4 customer number is kept in Customer.customerID; a second call finds it and only does what is missing,
 * so the method can be repeated (registration event, the storefront after a guest's upgrade, self-service).
 */
public class ConsumerAccountService
{
	private static final Logger LOG = Logger.getLogger(ConsumerAccountService.class);
	private static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
	/** Sales-area fields copied from the reference customer when it has them. */
	private static final String[] SALES_AREA_FIELDS = { "Currency", "CustomerPricingProcedure", "ShippingCondition",
			"CustomerPaymentTerms", "IncotermsClassification", "IncotermsLocation1", "IncotermsTransferLocation",
			"CustomerAccountAssignmentGroup", "CustomerGroup", "SalesDistrict", "PriceListType", "SupplyingPlant",
			"DeliveryPriority", "CustomerPriceGroup" };
	private static final long CACHE_MILLIS = 10 * 60 * 1000L;

	private S4ODataClient s4Client;
	private SscCaseClient sscClient;
	private ModelService modelService;
	private CustomerNameStrategy customerNameStrategy;
	private NewsletterService newsletterService;
	private LoyaltyService loyaltyService;

	private volatile Map<String, Object> referenceSalesArea;
	private volatile long referenceUntil;

	/** One step of the result: which system, what happened, whether it worked. */
	public static Map<String, Object> step(final String system, final String result, final boolean ok)
	{
		final Map<String, Object> step = new LinkedHashMap<>();
		step.put("system", system);
		step.put("result", result);
		step.put("ok", ok);
		return step;
	}

	/**
	 * Sets the consumer up wherever something is missing. Returns {customerNumber, complete, steps}; never throws
	 * for S/4 or Sales and Service Cloud problems (they are steps with ok=false).
	 */
	public Map<String, Object> ensureAccount(final CustomerModel customer, final BaseSiteModel site)
	{
		final List<Map<String, Object>> steps = new ArrayList<>();
		final Map<String, Object> result = new LinkedHashMap<>();
		result.put("steps", steps);
		if (customer == null || CustomerType.GUEST.equals(customer.getType()) || !CasiDirect.isDirectSite(site))
		{
			steps.add(step("Commerce", "Not a CASI Direct customer with an account: nothing to set up", true));
			result.put("complete", Boolean.FALSE);
			return result;
		}
		boolean complete = true;
		String number = customer.getCustomerID();
		try
		{
			if (number != null && CasiDirect.CUSTOMER_NUMBER.matcher(number).matches() && customerExists(number))
			{
				steps.add(step("S/4HANA", "Customer " + number, true));
			}
			else
			{
				number = createBusinessPartner(customer);
				customer.setCustomerID(number);
				modelService.save(customer);
				steps.add(step("S/4HANA", "Business partner created as customer " + number, true));
			}
		}
		catch (final S4Exception e)
		{
			LOG.warn("CASI Direct: no S/4 customer for " + customer.getUid() + ": " + e.getMessage());
			steps.add(step("S/4HANA", "Customer not created: " + e.getMessage(), false));
			number = null;
			complete = false;
		}
		if (number != null)
		{
			try
			{
				steps.add(step("Sales and Service Cloud", individualCustomer(customer, number), true));
			}
			catch (final SscException e)
			{
				LOG.warn("CASI Direct: no Sales and Service Cloud customer for " + customer.getUid() + ": " + e.getMessage());
				steps.add(step("Sales and Service Cloud", "Individual customer not created: " + e.getMessage(), false));
				complete = false;
			}
		}
		if (number != null && loyaltyService != null)
		{
			try
			{
				final String wallet = loyaltyService.ensureWallet(customer, site, number);
				if (wallet != null)
				{
					steps.add(step("Customer Loyalty Management", wallet, true));
				}
			}
			catch (final ClmException e)
			{
				LOG.warn("CASI Direct: no loyalty wallet for " + customer.getUid() + ": " + e.getMessage());
				// not part of "complete": the wallet is made up for in My wallet, and the kits must still be registered
				steps.add(step("Customer Loyalty Management", "Wallet not created: " + e.getMessage(), false));
			}
		}
		try
		{
			final String newsletter = newsletterService.attachToCustomer(customer, site);
			if (newsletter != null)
			{
				steps.add(step("Commerce", newsletter, true));
			}
		}
		catch (final RuntimeException e)
		{
			LOG.warn("CASI Direct: newsletter not carried over for " + customer.getUid(), e);
			steps.add(step("Commerce", "Newsletter subscription not carried over: " + e.getMessage(), false));
			complete = false;
		}
		result.put("customerNumber", number);
		result.put("complete", complete);
		return result;
	}

	private boolean customerExists(final String number)
	{
		try
		{
			return !s4Client.get(CasiDirect.BP_DESTINATION, "A_Customer('" + SscCaseClient.encode(number)
					+ "')?$format=json&$select=Customer").path("Customer").asText("").isEmpty();
		}
		catch (final S4Exception e)
		{
			if (e.getStatus() == 404)
			{
				return false;
			}
			throw e;
		}
	}

	private String createBusinessPartner(final CustomerModel customer)
	{
		final String[] names = names(customer);
		final String email = email(customer);
		final AddressModel source = address(customer);

		final Map<String, Object> address = new LinkedHashMap<>();
		address.put("Country", source != null && source.getCountry() != null ? source.getCountry().getIsocode()
				: CasiDirect.setting("defaultCountry", "DE"));
		if (source != null)
		{
			put(address, "StreetName", source.getStreetname() != null ? source.getStreetname() : source.getLine1(), 60);
			put(address, "HouseNumber", source.getStreetnumber() != null ? source.getStreetnumber() : source.getLine2(), 10);
			put(address, "PostalCode", source.getPostalcode(), 10);
			put(address, "CityName", source.getTown(), 40);
		}
		address.put("Language", "EN");
		if (CasiDirect.EMAIL.matcher(email).matches())
		{
			final Map<String, Object> mail = new LinkedHashMap<>();
			mail.put("EmailAddress", email);
			mail.put("IsDefaultEmailAddress", Boolean.TRUE);
			address.put("to_EmailAddress", List.of(mail));
		}

		final Map<String, Object> salesArea = new LinkedHashMap<>(referenceSalesArea());
		salesArea.put("SalesOrganization", CasiDirect.salesOrganization());
		salesArea.put("DistributionChannel", CasiDirect.distributionChannel());
		salesArea.put("Division", CasiDirect.division());
		final Map<String, Object> customerData = new LinkedHashMap<>();
		customerData.put("to_CustomerSalesArea", List.of(salesArea));

		final Map<String, Object> person = new LinkedHashMap<>();
		person.put("BusinessPartnerCategory", "1");
		person.put("FirstName", CasiDirect.cut(names[0], 40));
		person.put("LastName", CasiDirect.cut(names[1], 40));
		person.put("CorrespondenceLanguage", "EN");
		person.put("SearchTerm1", CasiDirect.cut(names[1], 20).toUpperCase(java.util.Locale.ROOT));
		person.put("SearchTerm2", CasiDirect.setting("searchTerm", "CASI-B2C"));
		person.put("to_BusinessPartnerRole", List.of(Map.of("BusinessPartnerRole", "FLCU00"), Map.of("BusinessPartnerRole", "FLCU01")));
		person.put("to_BusinessPartnerAddress", List.of(address));
		person.put("to_Customer", customerData);
		final JsonNode created = s4Client.post(CasiDirect.BP_DESTINATION, "A_BusinessPartner", person);
		final String number = created.path("Customer").asText("");
		return number.isEmpty() ? created.path("BusinessPartner").asText() : number;
	}

	/**
	 * Sales-area data of the reference customer (the fields above that it has filled in, and its tax
	 * classifications), read from S/4 and kept for ten minutes.
	 */
	private Map<String, Object> referenceSalesArea()
	{
		final Map<String, Object> cached = referenceSalesArea;
		if (cached != null && referenceUntil > System.currentTimeMillis())
		{
			return cached;
		}
		final String key = "A_CustomerSalesArea(Customer='" + SscCaseClient.encode(CasiDirect.referenceCustomer())
				+ "',SalesOrganization='" + SscCaseClient.encode(CasiDirect.salesOrganization())
				+ "',DistributionChannel='" + SscCaseClient.encode(CasiDirect.distributionChannel())
				+ "',Division='" + SscCaseClient.encode(CasiDirect.division()) + "')";
		final JsonNode row = s4Client.get(CasiDirect.BP_DESTINATION, key + "?$format=json&$expand=to_SalesAreaTax");
		final Map<String, Object> salesArea = new LinkedHashMap<>();
		for (final String field : SALES_AREA_FIELDS)
		{
			final String value = row.path(field).asText("");
			if (!value.isEmpty() && !"0".equals(value))
			{
				salesArea.put(field, value);
			}
		}
		final List<Map<String, Object>> taxes = new ArrayList<>();
		for (final JsonNode tax : row.path("to_SalesAreaTax").path("results"))
		{
			final Map<String, Object> copy = new LinkedHashMap<>();
			copy.put("DepartureCountry", tax.path("DepartureCountry").asText());
			copy.put("CustomerTaxCategory", tax.path("CustomerTaxCategory").asText());
			copy.put("CustomerTaxClassification", tax.path("CustomerTaxClassification").asText());
			taxes.add(copy);
		}
		if (!taxes.isEmpty())
		{
			salesArea.put("to_SalesAreaTax", taxes);
		}
		if (!salesArea.containsKey("Currency"))
		{
			throw new S4Exception(500, "Reference customer " + CasiDirect.referenceCustomer() + " has no sales area "
					+ CasiDirect.salesOrganization() + "/" + CasiDirect.distributionChannel() + "/" + CasiDirect.division());
		}
		referenceSalesArea = salesArea;
		referenceUntil = System.currentTimeMillis() + CACHE_MILLIS;
		return salesArea;
	}

	/** The Sales and Service Cloud id of the individual customer that carries this S/4 number, or null. */
	public String findIndividualCustomerId(final String number)
	{
		if (number == null || number.isBlank())
		{
			return null;
		}
		final JsonNode found = sscClient.get("individual-customer-service/individualCustomers?$top=1&$filter="
				+ SscCaseClient.encode("externalIds/externalId eq " + CasiDirect.literal(number)));
		return found.isArray() && !found.isEmpty() ? found.get(0).path("id").asText(null) : null;
	}

	/** Finds or creates the individual customer that carries the S/4 number; returns what was done, in words. */
	private String individualCustomer(final CustomerModel customer, final String number)
	{
		final JsonNode found = sscClient.get("individual-customer-service/individualCustomers?$top=1&$filter="
				+ SscCaseClient.encode("externalIds/externalId eq " + CasiDirect.literal(number)));
		if (found.isArray() && !found.isEmpty())
		{
			return "Individual customer " + found.get(0).path("displayId").asText() + " found";
		}
		final String[] names = names(customer);
		final Map<String, Object> body = new LinkedHashMap<>();
		body.put("givenName", CasiDirect.cut(names[0], 40));
		body.put("familyName", CasiDirect.cut(names[1], 40));
		body.put("lifeCycleStatus", "ACTIVE");
		body.put("customerRole", "CRM000");
		final String email = email(customer);
		if (CasiDirect.EMAIL.matcher(email).matches())
		{
			body.put("defaultCommunication", Map.of("eMail", email));
		}
		// The S/4 business partner and customer numbers (the same number for a consumer), like the B2B accounts.
		final String system = sscClient.setting("s4CommunicationSystemId", "");
		final boolean linked = UUID.matcher(system).matches();
		if (linked)
		{
			body.put("externalIds", List.of(externalId(number, system, "sap.oitc.888"), externalId(number, system, "sap.oitc.918")));
		}
		final JsonNode created = sscClient.post("individual-customer-service/individualCustomers", body);
		return "Individual customer " + created.path("displayId").asText() + " created"
				+ (linked ? "" : " without the S/4 number (s4CommunicationSystemId is not set)");
	}

	private static Map<String, Object> externalId(final String number, final String system, final String type)
	{
		final Map<String, Object> id = new LinkedHashMap<>();
		id.put("externalId", number);
		id.put("communicationSystemId", system);
		id.put("type", type);
		id.put("isDefault", Boolean.TRUE);
		return id;
	}

	/** First and last name; a single name is used for both (S/4 needs a last name for a person). */
	private String[] names(final CustomerModel customer)
	{
		final String name = customer.getName() == null || customer.getName().isBlank() ? email(customer) : customer.getName();
		final String[] split = customerNameStrategy.splitName(name);
		final String first = split != null && split.length > 0 && split[0] != null && !split[0].isBlank() ? split[0] : name;
		final String last = split != null && split.length > 1 && split[1] != null && !split[1].isBlank() ? split[1] : first;
		return new String[] { first, last };
	}

	public static String email(final CustomerModel customer)
	{
		final String contact = customer.getContactEmail();
		if (contact != null && !contact.isBlank())
		{
			return CasiDirect.normalizeEmail(contact);
		}
		final String uid = customer.getUid() == null ? "" : customer.getUid();
		// guests: "<guid>|<email>"
		return CasiDirect.normalizeEmail(uid.contains("|") ? uid.substring(uid.indexOf('|') + 1) : uid);
	}

	/** The customer's default delivery address, else default payment address, else any address, else null. */
	private static AddressModel address(final CustomerModel customer)
	{
		if (customer.getDefaultShipmentAddress() != null)
		{
			return customer.getDefaultShipmentAddress();
		}
		if (customer.getDefaultPaymentAddress() != null)
		{
			return customer.getDefaultPaymentAddress();
		}
		final Collection<AddressModel> addresses = customer.getAddresses();
		return addresses == null || addresses.isEmpty() ? null : addresses.iterator().next();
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

	public void setSscClient(final SscCaseClient sscClient)
	{
		this.sscClient = sscClient;
	}

	public void setModelService(final ModelService modelService)
	{
		this.modelService = modelService;
	}

	public void setCustomerNameStrategy(final CustomerNameStrategy customerNameStrategy)
	{
		this.customerNameStrategy = customerNameStrategy;
	}

	public void setNewsletterService(final NewsletterService newsletterService)
	{
		this.newsletterService = newsletterService;
	}

	public void setLoyaltyService(final LoyaltyService loyaltyService)
	{
		this.loyaltyService = loyaltyService;
	}
}
