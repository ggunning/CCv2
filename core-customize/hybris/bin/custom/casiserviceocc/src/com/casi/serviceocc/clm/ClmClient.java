package com.casi.serviceocc.clm;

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
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Minimal client for SAP Customer Loyalty Management (CLM), configured through a Commerce ConsumedDestination
 * (property casiserviceocc.loyalty.destination, default casiLoyaltyDestination):
 *   URL        = the regional API gateway, https://api.&lt;region&gt;.clm.cloud.sap (no tenant label)
 *   credential = Basic credential holding the client ID and client secret of the CLM API client
 *   additional properties (each falls back to casiserviceocc.loyalty.&lt;name&gt;):
 *     tokenUrl, tokenResource, workspaceId, regionId, brandId, clubId, storeId, features, registrationConsents
 * Every call goes to {URL}/admin/{service}/v1/workspaces/{workspaceId}/{path}; the services are walletconnect (a
 * member's own wallet), backendservices (back office), dataproducts (configuration) and checkoutconnect.
 * Token: POST {tokenUrl} grant_type=client_credentials&amp;resource={tokenResource}, the client as HTTP Basic auth.
 * Without the resource the token has no app_tid claim and the gateway answers 401.
 *
 * settings() reads the destination and must run on a thread with a Commerce tenant; call() is plain HTTP.
 */
public class ClmClient
{
	public static final String WALLET = "walletconnect";
	public static final String BACKEND = "backendservices";
	public static final String DATA = "dataproducts";

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final String DESTINATION_PROPERTY = "casiserviceocc.loyalty.destination";
	private static final String DEFAULT_DESTINATION = "casiLoyaltyDestination";

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();

	private FlexibleSearchService flexibleSearchService;

	private String token;
	private String tokenKey;
	private long tokenExpires;

	/** Error from Customer Loyalty Management or from the set-up; status is an HTTP status to pass on. */
	public static class ClmException extends RuntimeException
	{
		private final int status;

		public ClmException(final int status, final String message)
		{
			super(message);
			this.status = status;
		}

		public int getStatus()
		{
			return status;
		}
	}

	/** Where and as whom to call, and the workspace's IDs; a snapshot of the destination. */
	public static final class Settings
	{
		final String apiUrl;
		final String tokenUrl;
		final String tokenResource;
		final String clientId;
		final String clientSecret;
		final String workspaceId;
		final String regionId;
		final String brandId;
		final String clubId;
		final String storeId;
		final Set<String> features;
		final Set<String> registrationConsents;

		Settings(final String apiUrl, final String clientId, final String clientSecret, final Map<String, String> own)
		{
			this.apiUrl = apiUrl;
			this.clientId = clientId;
			this.clientSecret = clientSecret;
			this.tokenUrl = setting(own, "tokenUrl", "");
			this.tokenResource = setting(own, "tokenResource", "");
			this.workspaceId = setting(own, "workspaceId", "");
			this.regionId = setting(own, "regionId", "");
			this.brandId = setting(own, "brandId", "");
			this.clubId = setting(own, "clubId", "");
			this.storeId = setting(own, "storeId", "");
			this.features = list(setting(own, "features", "wallet,points,benefits"));
			this.registrationConsents = list(setting(own, "registrationConsents", ""));
		}

		public boolean has(final String feature)
		{
			return features.contains(feature);
		}

		public Set<String> getFeatures()
		{
			return features;
		}

		public String getRegionId()
		{
			return regionId;
		}

		public String getBrandId()
		{
			return brandId;
		}

		public String getClubId()
		{
			return clubId;
		}

		public String getStoreId()
		{
			return storeId;
		}

		public Set<String> getRegistrationConsents()
		{
			return registrationConsents;
		}
	}

	/** The settings, or null when the destination is missing or incomplete: loyalty is optional. */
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
		final Settings settings = new Settings(url.replaceAll("/+$", ""), basic.getUsername(), basic.getPassword(),
				destination.getAdditionalProperties());
		return settings.tokenUrl.isEmpty() || settings.workspaceId.isEmpty() || settings.regionId.isEmpty() ? null : settings;
	}

	private static String setting(final Map<String, String> own, final String name, final String fallback)
	{
		final String value = own == null ? null : own.get(name);
		if (value != null && !value.isBlank())
		{
			return value.trim();
		}
		final String configured = Config.getString("casiserviceocc.loyalty." + name, fallback);
		return configured == null || configured.isBlank() ? fallback : configured.trim();
	}

	private static Set<String> list(final String value)
	{
		final Set<String> set = new LinkedHashSet<>();
		Arrays.stream(value.split(",")).map(String::trim).filter(s -> !s.isEmpty()).forEach(set::add);
		return set;
	}

	public JsonNode get(final Settings settings, final String service, final String path)
	{
		return call(settings, "GET", service, path, null);
	}

	public JsonNode post(final Settings settings, final String service, final String path, final Object body)
	{
		return call(settings, "POST", service, path, body);
	}

	/**
	 * One call; path is relative to the workspace (already URL-encoded where needed). Returns the JSON answer, an empty
	 * object for an empty one. Throws ClmException with CLM's own message for every answer from 400 up.
	 */
	public JsonNode call(final Settings settings, final String method, final String service, final String path, final Object body)
	{
		final String url = settings.apiUrl + "/admin/" + service + "/v1/workspaces/" + settings.workspaceId + "/" + path;
		HttpResponse<String> response = execute(request(settings, method, url, body, false));
		if (response.statusCode() == 401)
		{
			// the token was revoked or expired early: one more try with a new one
			response = execute(request(settings, method, url, body, true));
		}
		final String text = response.body();
		JsonNode json = MAPPER.createObjectNode();
		try
		{
			if (text != null && !text.isBlank())
			{
				json = MAPPER.readTree(text);
			}
		}
		catch (final IOException e)
		{
			// not JSON: an HTML error page of the gateway
		}
		if (response.statusCode() >= 400)
		{
			final String message = json.path("error").path("message").asText("");
			throw new ClmException(response.statusCode(), message.isEmpty()
					? "Customer Loyalty Management answered " + response.statusCode() + " to " + method + " " + service + "/" + path
					: message);
		}
		return json;
	}

	private HttpRequest request(final Settings settings, final String method, final String url, final Object body,
			final boolean newToken)
	{
		final HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
				.header("Authorization", "Bearer " + token(settings, newToken)).header("Accept", "application/json");
		if ("GET".equals(method))
		{
			return builder.GET().build();
		}
		if (body == null)
		{
			return builder.method(method, HttpRequest.BodyPublishers.noBody()).build();
		}
		try
		{
			return builder.header("Content-Type", "application/json")
					.method(method, HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body), StandardCharsets.UTF_8)).build();
		}
		catch (final IOException e)
		{
			throw new ClmException(500, "Cannot serialise the request: " + e.getMessage());
		}
	}

	private synchronized String token(final Settings settings, final boolean renew)
	{
		final String key = settings.tokenUrl + "|" + settings.clientId + "|" + settings.tokenResource;
		if (!renew && token != null && key.equals(tokenKey) && System.currentTimeMillis() < tokenExpires)
		{
			return token;
		}
		final String basic = Base64.getEncoder()
				.encodeToString((settings.clientId + ":" + settings.clientSecret).getBytes(StandardCharsets.UTF_8));
		final String form = "grant_type=client_credentials" + (settings.tokenResource.isEmpty() ? ""
				: "&resource=" + URLEncoder.encode(settings.tokenResource, StandardCharsets.UTF_8));
		final HttpRequest request = HttpRequest.newBuilder(URI.create(settings.tokenUrl)).timeout(Duration.ofSeconds(30))
				.header("Authorization", "Basic " + basic).header("Content-Type", "application/x-www-form-urlencoded")
				.header("Accept", "application/json").POST(HttpRequest.BodyPublishers.ofString(form)).build();
		final HttpResponse<String> response = execute(request);
		if (response.statusCode() >= 400)
		{
			throw new ClmException(502, "Customer Loyalty Management gave no token (" + response.statusCode()
					+ "): check the destination's credential, tokenUrl and tokenResource");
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
			throw new ClmException(502, "Unreadable token response from Customer Loyalty Management");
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
			throw new ClmException(502, "Customer Loyalty Management is not reachable: " + e.getMessage());
		}
		catch (final InterruptedException e)
		{
			Thread.currentThread().interrupt();
			throw new ClmException(502, "Interrupted calling Customer Loyalty Management");
		}
	}

	/** Percent-encodes one path segment. */
	public static String encode(final String value)
	{
		return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8).replace("+", "%20");
	}

	public void setFlexibleSearchService(final FlexibleSearchService flexibleSearchService)
	{
		this.flexibleSearchService = flexibleSearchService;
	}
}
