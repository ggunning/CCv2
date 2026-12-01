package com.casi.serviceocc.controllers;

import com.casi.serviceocc.CustomerContext;
import com.casi.serviceocc.direct.CasiDirect;
import com.casi.serviceocc.ec.EngagementEvents;
import de.hybris.platform.basecommerce.model.site.BaseSiteModel;
import de.hybris.platform.core.model.order.CartModel;
import de.hybris.platform.core.model.user.UserModel;
import de.hybris.platform.search.restriction.SearchRestrictionService;
import de.hybris.platform.servicelayer.search.FlexibleSearchQuery;
import de.hybris.platform.servicelayer.search.FlexibleSearchService;
import de.hybris.platform.servicelayer.session.SessionExecutionBody;
import de.hybris.platform.servicelayer.session.SessionService;
import de.hybris.platform.servicelayer.user.UserService;
import de.hybris.platform.site.BaseSiteService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.annotation.Secured;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * CASI Direct -> SAP Engagement Cloud, the storefront's part (EngagementEvents).
 *
 * POST /occ/v2/{baseSiteId}/users/{userId}/casiengagement   {"type":"product_viewed","data":{"code":"..","name":".."}}
 *      types: product_viewed, category_viewed, search, cart_updated. 202 always; anonymous visitors are ignored.
 * GET  /occ/v2/{baseSiteId}/users/{userId}/casiengagement/carts/{cartId}
 *      the cart's abandonment clock for the timer on the cart page:
 *      {"thresholdSeconds":60,"lastModified":"..","serverTime":"..","idleSeconds":12,
 *       "status":"WAITING|SENDING|SENT|FAILED|ANONYMOUS|EMPTY|OFF","sentAt":"..","message":".."}
 *      Asking when the time is up sends the event at once. cartId = the cart's code, or its guid for "anonymous".
 */
@Controller
@RequestMapping(value = "/{baseSiteId}/users/{userId}/casiengagement")
public class EngagementController
{
	private EngagementEvents engagementEvents;
	private UserService userService;
	private BaseSiteService baseSiteService;
	private FlexibleSearchService flexibleSearchService;
	private SessionService sessionService;
	private SearchRestrictionService searchRestrictionService;

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_GUEST", "ROLE_CLIENT", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
	@ResponseBody
	@SuppressWarnings("unchecked")
	public ResponseEntity<Map<String, Object>> track(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @RequestBody final Map<String, Object> request)
	{
		final BaseSiteModel site = baseSiteService.getCurrentBaseSite();
		if (!CasiDirect.isDirectSite(site))
		{
			return CustomerContext.error(404, "EngagementError", "This shop reports nothing to Engagement Cloud");
		}
		final Object data = request.get("data");
		final boolean known = engagementEvents.track(userService.getCurrentUser(), site.getUid(),
				String.valueOf(request.get("type")), data instanceof Map ? (Map<String, Object>) data : Map.of());
		if (!known)
		{
			return CustomerContext.error(400, "EngagementError", "Unknown event type");
		}
		final Map<String, Object> body = new LinkedHashMap<>();
		body.put("accepted", Boolean.TRUE);
		return ResponseEntity.status(HttpStatus.ACCEPTED).body(body);
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_GUEST", "ROLE_CLIENT", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@GetMapping(value = "/carts/{cartId}", produces = MediaType.APPLICATION_JSON_VALUE)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> cart(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @PathVariable("cartId") final String cartId)
	{
		final BaseSiteModel site = baseSiteService.getCurrentBaseSite();
		if (!CasiDirect.isDirectSite(site))
		{
			return CustomerContext.error(404, "EngagementError", "This shop reports nothing to Engagement Cloud");
		}
		final UserModel user = userService.getCurrentUser();
		final CartModel cart = find(cartId, user, site);
		if (cart == null)
		{
			return CustomerContext.error(404, "EngagementError", "Cart not found");
		}
		return ResponseEntity.ok(engagementEvents.cartState(cart));
	}

	/** The caller's own cart: by code for someone signed in, by guid (which only its owner knows) otherwise. */
	private CartModel find(final String cartId, final UserModel user, final BaseSiteModel site)
	{
		if (cartId == null || !cartId.matches("[A-Za-z0-9\\-]{1,64}"))
		{
			return null;
		}
		final boolean anonymous = userService.isAnonymousUser(user);
		return (CartModel) sessionService.executeInLocalView(new SessionExecutionBody()
		{
			@Override
			public Object execute()
			{
				searchRestrictionService.disableSearchRestrictions();
				final FlexibleSearchQuery query = new FlexibleSearchQuery(anonymous
						? "SELECT {pk} FROM {Cart} WHERE {guid} = ?id AND {site} = ?site"
						: "SELECT {pk} FROM {Cart} WHERE {code} = ?id AND {user} = ?user AND {site} = ?site");
				query.addQueryParameter("id", cartId);
				query.addQueryParameter("site", site);
				if (!anonymous)
				{
					query.addQueryParameter("user", user);
				}
				final List<CartModel> result = flexibleSearchService.<CartModel> search(query).getResult();
				return result.isEmpty() ? null : result.get(0);
			}
		}, userService.getAdminUser());
	}

	public void setEngagementEvents(final EngagementEvents engagementEvents)
	{
		this.engagementEvents = engagementEvents;
	}

	public void setUserService(final UserService userService)
	{
		this.userService = userService;
	}

	public void setBaseSiteService(final BaseSiteService baseSiteService)
	{
		this.baseSiteService = baseSiteService;
	}

	public void setFlexibleSearchService(final FlexibleSearchService flexibleSearchService)
	{
		this.flexibleSearchService = flexibleSearchService;
	}

	public void setSessionService(final SessionService sessionService)
	{
		this.sessionService = sessionService;
	}

	public void setSearchRestrictionService(final SearchRestrictionService searchRestrictionService)
	{
		this.searchRestrictionService = searchRestrictionService;
	}
}
