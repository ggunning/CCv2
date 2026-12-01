package com.casi.serviceocc.controllers;

import com.casi.serviceocc.CustomerContext;
import com.casi.serviceocc.direct.ConsumerAccountService;
import com.casi.serviceocc.direct.ProductRegistrationService;
import de.hybris.platform.site.BaseSiteService;
import de.hybris.platform.core.model.user.CustomerModel;
import de.hybris.platform.core.model.user.UserModel;
import de.hybris.platform.servicelayer.user.UserService;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.annotation.Secured;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * CASI Direct: the consumer's accounts in S/4 and Sales and Service Cloud (ConsumerAccountService).
 * Registration does this on its own (RegisterEvent); the storefront calls POST after a guest kept their account on
 * the order confirmation page, and whenever GET says the account is not linked yet. Repeating it is harmless.
 *
 * GET  /occ/v2/{baseSiteId}/users/{userId}/casiaccount  {"customerNumber":"..."|null,"linked":true|false}
 * POST /occ/v2/{baseSiteId}/users/{userId}/casiaccount  {"customerNumber":"...","complete":true|false,"steps":[...]}
 */
@Controller
@RequestMapping(value = "/{baseSiteId}/users/{userId}/casiaccount")
public class ConsumerAccountController
{
	private ConsumerAccountService consumerAccountService;
	private ProductRegistrationService productRegistrationService;
	private UserService userService;
	private BaseSiteService baseSiteService;

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> get(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId)
	{
		final UserModel user = userService.getCurrentUser();
		if (!(user instanceof CustomerModel) || userService.isAnonymousUser(user))
		{
			return CustomerContext.error(403, "ConsumerAccountError", "Sign in first");
		}
		final String number = ((CustomerModel) user).getCustomerID();
		final Map<String, Object> body = new LinkedHashMap<>();
		body.put("customerNumber", number);
		body.put("linked", number != null && !number.isBlank());
		return ResponseEntity.ok(body);
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> ensure(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId)
	{
		final UserModel user = userService.getCurrentUser();
		if (!(user instanceof CustomerModel) || userService.isAnonymousUser(user))
		{
			return CustomerContext.error(403, "ConsumerAccountError", "Sign in first");
		}
		final Map<String, Object> result = consumerAccountService.ensureAccount((CustomerModel) user, baseSiteService.getCurrentBaseSite());
		if (Boolean.TRUE.equals(result.get("complete")) && productRegistrationService != null)
		{
			// a guest who just kept their account: the kits of their orders are registered now (never throws)
			result.put("products", productRegistrationService.registerOrders((CustomerModel) user));
		}
		return ResponseEntity.ok(result);
	}

	public void setConsumerAccountService(final ConsumerAccountService consumerAccountService)
	{
		this.consumerAccountService = consumerAccountService;
	}

	public void setProductRegistrationService(final ProductRegistrationService productRegistrationService)
	{
		this.productRegistrationService = productRegistrationService;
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
