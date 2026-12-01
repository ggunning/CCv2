package com.casi.serviceocc.ec;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.hybris.platform.apiregistryservices.model.AbstractCredentialModel;
import de.hybris.platform.apiregistryservices.model.BasicCredentialModel;
import de.hybris.platform.apiregistryservices.model.ConsumedDestinationModel;
import de.hybris.platform.servicelayer.search.FlexibleSearchQuery;
import de.hybris.platform.servicelayer.search.FlexibleSearchService;
import de.hybris.platform.util.Config;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal client for SAP Engagement Cloud (enterprise edition), configured through a Commerce ConsumedDestination
 * (property casiserviceocc.ec.destination, default casiEngagementCloudDestination):
 *   URL        = the account's API host, https://&lt;account-id&gt;.api.cloud.sap.emarsys.net
 *   credential = Basic credential holding the client ID and client secret of an API credential of type OIDC
 *   additional properties (each falls back to casiserviceocc.ec.&lt;name&gt;): tokenUrl, businessArea, integration
 * Calls used:
 *   POST {tokenUrl}                                grant_type=client_credentials, the client as HTTP Basic auth
 *   POST /api/contact/v1/contacts/bulk             create a contact ("already exists" is fine)
 *   GET  /api/engagementevent/v1/integrations      find the integration by name, then its event types
 *   POST /api/engagementevent/v1/integrations/{id}/eventConfigurations/{id}/events   send one event (202)
 *
 * settings() reads the destination and must run on a thread with a Commerce tenant; everything that takes a
 * Settings object is plain HTTP and can run on any thread (EngagementEvents sends in the background).
 */
public class EngagementCloudClient
{
	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final String DESTINATION_PROPERTY = "casiserviceocc.ec.destination";
	private static final String DEFAULT_DESTINATION = "casiEngagementCloudDestination";
	private static final long LOOKUP_MILLIS = 10 * 60 * 1000L;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
	private final Set<String> knownContacts = Collections.newSetFromMap(new ConcurrentHashMap<>());

	private FlexibleSearchService flexibleSearchService;

	private String token;
	private String tokenKey;
	private long tokenExpires;
	private Map<String, String> eventTypes = Map.of();
	private String eventTypesKey;
	private String integrationId;
	private long eventTypesRead;

	/** Error from Engagement Cloud or from the set-up. */
	public static class EngagementException extends RuntimeException
	{
		public EngagementException(final String message)
		{
			super(message);
		}
	}

	/** Where and as whom to call; a snapshot of the destination. */
	public static final class Settings
	{
		final String apiUrl;
		final String tokenUrl;
		final String clientId;
		final String clientSecret;
		final String businessArea;
		final String integration;

		Settings(final String apiUrl, final String tokenUrl, final String clientId, final String clientSecret,
				final String businessArea, final String integration)
		{
			this.apiUrl = apiUrl;
			this.tokenUrl = tokenUrl;
			this.clientId = clientId;
			this.clientSecret = clientSecret;
			this.businessArea = businessArea;
			this.integration = integration;
		}

		public String getBusinessArea()
		{
			return businessArea;
		}
	}

	/** The settings, or null when the destination is missing or incomplete: Engagement Cloud is optional. */
	public Settings settings()
	{
		final String id = Config.getString(DESTINATION_PROPERTY, DEFAULT_DESTINATION);
		final FlexibleSearchQuery query = new FlexibleSearchQuery(
				"SELECT {pk} FROM {ConsumedDestination} WHERE {id} = ?id AND {active} = ?active ORDER BY {pk}");
		query.addQueryParameter("id", id);
		query.addQueryParameter("active", Boolean.TRUE);
		final List<ConsumedDestinationModel> result = flexibleSearchService.<ConsumedDestinationModel> search(query).getResult();
		if (result.isEmpty())
		{
			return null;
		}
		final ConsumedDestinationModel destination = result.get(0);
		final AbstractCredentialModel credential = destination.getCredential();
		final String url = destination.getUrl();
		if (!(credential instanceof BasicCredentialModel) || url == null || url.isBlank())
		{
			return null;
		}
		final BasicCredentialModel basic = (BasicCredentialModel) credential;
		if (basic.getUsername() == null || basic.getPassword() == null)
		{
			return null;
		}
		final Map<String, String> own = destination.getAdditionalProperties();
		return new Settings(url.replaceAll("/+$", ""), setting(own, "tokenUrl", "https://auth.emarsys.net/oauth2/token"),
				basic.getUsername(), basic.getPassword(), setting(own, "businessArea", "DE"),
				setting(own, "integration", "CASI Direct"));
	}

	private static String setting(final Map<String, String> own, final String name, final String fallback)
	{
		final String value = own == null ? null : own.get(name);
		if (value != null && !value.isBlank())
		{
			return value.trim();
		}
		final String configured = Config.getString("casiserviceocc.ec." + name, fallback);
		return configured == null || configured.isBlank() ? fallback : configured.trim();
	}

	/**
	 * Makes sure a contact with this email address exists, in the settings' business area and WITHOUT an opt-in:
	 * events can only be attached to a contact that exists. An existing contact is left exactly as it is.
	 */
	public void ensureContact(final Settings settings, final String email, final String firstName, final String lastName)
	{
		if (knownContacts.contains(email))
		{
			return;
		}
		final Map<String, Object> fields = new LinkedHashMap<>();
		if (firstName != null && !firstName.isBlank())
		{
			fields.put("firstName", firstName);
		}
		if (lastName != null && !lastName.isBlank())
		{
			fields.put("lastName", lastName);
		}
		final Map<String, Object> contact = new LinkedHashMap<>();
		contact.put("keyFieldValue", email);
		contact.put("fields", fields);
		contact.put("businessAreas", Map.of(settings.businessArea, Map.of()));
		final Map<String, Object> body = new LinkedHashMap<>();
		body.put("keyFieldName", "primaryEmail");
		body.put("contacts", List.of(contact));
		// 200 with "createdContacts" or with an "already-exists" detail: either way the contact is there now.
		send(settings, "POST", "/api/contact/v1/contacts/bulk", body);
		if (knownContacts.size() > 20000)
		{
			knownContacts.clear();
		}
		knownContacts.add(email);
	}

	/** Sends one event of the event type with this technical ID (eventTypeId, e.g. casi_order_placed). */
	public void sendEvent(final Settings settings, final String eventTypeId, final Map<String, Object> payload)
	{
		final String configuration = eventTypes(settings).get(eventTypeId);
		if (configuration == null)
		{
			throw new EngagementException("Engagement Cloud integration '" + settings.integration + "' has no active event type "
					+ eventTypeId);
		}
		send(settings, "POST", "/api/engagementevent/v1/integrations/" + integrationId + "/eventConfigurations/" + configuration
				+ "/events", payload);
	}

	/** eventTypeId -> configuration ID of the integration named in the settings; read every ten minutes. */
	private synchronized Map<String, String> eventTypes(final Settings settings)
	{
		final String key = settings.apiUrl + "|" + settings.integration;
		if (key.equals(eventTypesKey) && !eventTypes.isEmpty() && System.currentTimeMillis() - eventTypesRead < LOOKUP_MILLIS)
		{
			return eventTypes;
		}
		String found = null;
		for (final JsonNode integration : send(settings, "GET", "/api/engagementevent/v1/integrations", null).path("value"))
		{
			if (settings.integration.equals(integration.path("integrationName").asText()))
			{
				found = integration.path("id").asText();
			}
		}
		if (found == null)
		{
			throw new EngagementException("Engagement Cloud has no integration named '" + settings.integration + "'");
		}
		final Map<String, String> types = new LinkedHashMap<>();
		for (final JsonNode configuration : send(settings, "GET",
				"/api/engagementevent/v1/integrations/" + found + "/eventConfigurations", null).path("value"))
		{
			if ("ACTIVE".equals(configuration.path("lifecycleStatus").asText()))
			{
				types.put(configuration.path("eventTypeId").asText(), configuration.path("id").asText());
			}
		}
		integrationId = found;
		eventTypes = types;
		eventTypesKey = key;
		eventTypesRead = System.currentTimeMillis();
		return types;
	}

	private JsonNode send(final Settings settings, final String method, final String path, final Object body)
	{
		HttpResponse<String> response = execute(request(settings, method, path, body, false));
		if (response.statusCode() == 401)
		{
			// the token was revoked or expired early: one more try with a new one
			response = execute(request(settings, method, path, body, true));
		}
		if (response.statusCode() >= 400)
		{
			throw new EngagementException("Engagement Cloud answered " + response.statusCode() + " to " + method + " " + path + ": "
					+ shorten(response.body()));
		}
		final String text = response.body();
		try
		{
			return text == null || text.isBlank() ? MAPPER.createObjectNode() : MAPPER.readTree(text);
		}
		catch (final IOException e)
		{
			return MAPPER.createObjectNode();
		}
	}

	private HttpRequest request(final Settings settings, final String method, final String path, final Object body,
			final boolean newToken)
	{
		final HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(settings.apiUrl + path))
				.timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + token(settings, newToken))
				.header("Accept", "application/json");
		if (body == null)
		{
			return builder.GET().build();
		}
		try
		{
			return builder.header("Content-Type", "application/json")
					.method(method, HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body), StandardCharsets.UTF_8)).build();
		}
		catch (final IOException e)
		{
			throw new EngagementException("Cannot serialise the request: " + e.getMessage());
		}
	}

	private synchronized String token(final Settings settings, final boolean renew)
	{
		final String key = settings.tokenUrl + "|" + settings.clientId;
		if (!renew && token != null && key.equals(tokenKey) && System.currentTimeMillis() < tokenExpires)
		{
			return token;
		}
		final String basic = Base64.getEncoder()
				.encodeToString((settings.clientId + ":" + settings.clientSecret).getBytes(StandardCharsets.UTF_8));
		final HttpRequest request = HttpRequest.newBuilder(URI.create(settings.tokenUrl)).timeout(Duration.ofSeconds(30))
				.header("Authorization", "Basic " + basic).header("Content-Type", "application/x-www-form-urlencoded")
				.header("Accept", "application/json").POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials")).build();
		final HttpResponse<String> response = execute(request);
		if (response.statusCode() >= 400)
		{
			throw new EngagementException("Engagement Cloud gave no token (" + response.statusCode() + "): check the client ID and "
					+ "secret of the destination's credential");
		}
		try
		{
			final JsonNode json = MAPPER.readTree(response.body());
			token = json.path("access_token").asText();
			tokenKey = key;
			tokenExpires = System.currentTimeMillis() + Math.max(60, json.path("expires_in").asLong(3600) - 120) * 1000L;
			return token;
		}
		catch (final IOException e)
		{
			throw new EngagementException("Unreadable token response from Engagement Cloud");
		}
	}

	private HttpResponse<String> execute(final HttpRequest request)
	{
		try
		{
			return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		}
		catch (final IOException e)
		{
			throw new EngagementException("Engagement Cloud is not reachable: " + e.getMessage());
		}
		catch (final InterruptedException e)
		{
			Thread.currentThread().interrupt();
			throw new EngagementException("Interrupted calling Engagement Cloud");
		}
	}

	private static String shorten(final String body)
	{
		return body == null ? "" : body.substring(0, Math.min(300, body.length())).replaceAll("\\s+", " ");
	}

	public void setFlexibleSearchService(final FlexibleSearchService flexibleSearchService)
	{
		this.flexibleSearchService = flexibleSearchService;
	}
}
