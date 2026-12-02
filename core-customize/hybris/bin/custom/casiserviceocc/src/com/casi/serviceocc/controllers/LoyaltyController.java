package com.casi.serviceocc.controllers;

import com.casi.serviceocc.CustomerContext;
import com.casi.serviceocc.clm.ClmClient.ClmException;
import com.casi.serviceocc.clm.LoyaltyService;
import de.hybris.platform.basecommerce.model.site.BaseSiteModel;
import de.hybris.platform.core.model.user.CustomerModel;
import de.hybris.platform.core.model.user.UserModel;
import de.hybris.platform.servicelayer.user.UserService;
import de.hybris.platform.site.BaseSiteService;

import java.util.Map;
import java.util.function.BiConsumer;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.annotation.Secured;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * Loyalty (LoyaltyService, SAP Customer Loyalty Management): the signed-in customer's own wallet. Every call acts on
 * the caller's wallet only; other members are named by their member number. What is offered depends on the shop's
 * loyalty features; a feature that is off answers 403. Every change answers with the wallet as GET does.
 *
 * GET    /occ/v2/{baseSiteId}/users/{userId}/casiloyalty                           the wallet (LoyaltyService.overview)
 * POST   .../casiloyalty/join                                                      wallet + club for a customer without one
 * PUT    .../casiloyalty/consents                {"<consent id>": true|false, ...}
 * POST   .../casiloyalty/rewards/{offerId}/exchange                                points for a reward
 * POST   .../casiloyalty/promotions/{promotionId}/codes                            -> {code, status, wallet}
 * POST   .../casiloyalty/gifts                   {"memberNumber", "points", "reason"?}
 * POST   .../casiloyalty/group                   {"name"}                          create a group (the caller owns it)
 * DELETE .../casiloyalty/group                                                     the owner deletes it, a member leaves
 * POST   .../casiloyalty/group/members           {"memberNumber"}                  owner only
 * DELETE .../casiloyalty/group/members/{memberNumber}                              owner only
 * POST   .../casiloyalty/giftcards               {"token"}                         claim a payment card
 * PUT    .../casiloyalty/giftcards/{token}/digital   {"digitalUse": true|false}
 */
@Controller
@RequestMapping(value = "/{baseSiteId}/users/{userId}/casiloyalty")
public class LoyaltyController
{
	private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

	private LoyaltyService loyaltyService;
	private UserService userService;
	private BaseSiteService baseSiteService;

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@GetMapping(produces = JSON)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> overview(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId)
	{
		return answer((customer, site) -> { });
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PostMapping(value = "/join", produces = JSON)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> join(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId)
	{
		return answer((customer, site) -> loyaltyService.join(customer, site));
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PutMapping(value = "/consents", consumes = JSON, produces = JSON)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> consents(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @RequestBody final Map<String, Object> request)
	{
		return answer((customer, site) -> loyaltyService.consents(customer, site, request));
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PostMapping(value = "/rewards/{offerId}/exchange", produces = JSON)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> exchange(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @PathVariable("offerId") final String offerId)
	{
		return answer((customer, site) -> loyaltyService.exchange(customer, site, offerId));
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PostMapping(value = "/promotions/{promotionId}/codes", produces = JSON)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> code(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @PathVariable("promotionId") final String promotionId)
	{
		try
		{
			final CustomerModel customer = customer();
			final BaseSiteModel site = baseSiteService.getCurrentBaseSite();
			final Map<String, Object> issued = loyaltyService.issueCode(customer, site, promotionId);
			issued.put("wallet", loyaltyService.overview(customer, site));
			return ResponseEntity.ok(issued);
		}
		catch (final ClmException e)
		{
			return error(e);
		}
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PostMapping(value = "/gifts", consumes = JSON, produces = JSON)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> gift(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @RequestBody final Map<String, Object> request)
	{
		return answer((customer, site) -> loyaltyService.gift(customer, site, text(request.get("memberNumber")),
				number(request.get("points")), text(request.get("reason"))));
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PostMapping(value = "/group", consumes = JSON, produces = JSON)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> createGroup(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @RequestBody final Map<String, Object> request)
	{
		return answer((customer, site) -> loyaltyService.createGroup(customer, site, text(request.get("name"))));
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@DeleteMapping(value = "/group", produces = JSON)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> leaveGroup(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId)
	{
		return answer((customer, site) -> loyaltyService.leaveGroup(customer, site));
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PostMapping(value = "/group/members", consumes = JSON, produces = JSON)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> addMember(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @RequestBody final Map<String, Object> request)
	{
		return answer((customer, site) -> loyaltyService.addToGroup(customer, site, text(request.get("memberNumber"))));
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@DeleteMapping(value = "/group/members/{memberNumber}", produces = JSON)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> removeMember(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @PathVariable("memberNumber") final String memberNumber)
	{
		return answer((customer, site) -> loyaltyService.removeFromGroup(customer, site, memberNumber));
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PostMapping(value = "/giftcards", consumes = JSON, produces = JSON)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> claimCard(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @RequestBody final Map<String, Object> request)
	{
		return answer((customer, site) -> loyaltyService.claimCard(customer, site, text(request.get("token"))));
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PutMapping(value = "/giftcards/{token}/digital", consumes = JSON, produces = JSON)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> digitalUse(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @PathVariable("token") final String token,
			@RequestBody final Map<String, Object> request)
	{
		return answer((customer, site) -> loyaltyService.digitalUse(customer, site, token,
				Boolean.TRUE.equals(request.get("digitalUse"))));
	}

	/** Does the change as the signed-in customer, then answers with their wallet. */
	private ResponseEntity<Map<String, Object>> answer(final BiConsumer<CustomerModel, BaseSiteModel> change)
	{
		try
		{
			final CustomerModel customer = customer();
			final BaseSiteModel site = baseSiteService.getCurrentBaseSite();
			change.accept(customer, site);
			return ResponseEntity.ok(loyaltyService.overview(customer, site));
		}
		catch (final ClmException e)
		{
			return error(e);
		}
	}

	private CustomerModel customer()
	{
		final UserModel user = userService.getCurrentUser();
		if (!(user instanceof CustomerModel) || userService.isAnonymousUser(user))
		{
			throw new ClmException(403, "Sign in to see your wallet");
		}
		return (CustomerModel) user;
	}

	private static String text(final Object value)
	{
		return value == null ? "" : String.valueOf(value).strip();
	}

	private static double number(final Object value)
	{
		try
		{
			return value instanceof Number ? ((Number) value).doubleValue() : Double.parseDouble(text(value));
		}
		catch (final NumberFormatException e)
		{
			return Double.NaN;
		}
	}

	private static ResponseEntity<Map<String, Object>> error(final ClmException e)
	{
		// CLM's 401/5xx are the shop's problem, not the shopper's sign-in: answer 502
		final int status = e.getStatus() == 401 || e.getStatus() >= 500 ? 502 : e.getStatus();
		return CustomerContext.error(status, "LoyaltyError", e.getMessage());
	}

	public void setLoyaltyService(final LoyaltyService loyaltyService)
	{
		this.loyaltyService = loyaltyService;
	}

	public void setUserService(final UserService userService)
	{
		this.userService = userService;
	}

	public void setBaseSiteService(final BaseSiteService baseSiteService)
	{
		this.baseSiteService = baseSiteService;
	}
}
