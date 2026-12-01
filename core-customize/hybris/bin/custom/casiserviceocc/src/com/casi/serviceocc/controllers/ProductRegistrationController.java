package com.casi.serviceocc.controllers;

import com.casi.serviceocc.CustomerContext;
import com.casi.serviceocc.direct.ProductRegistrationService;
import com.casi.serviceocc.ssc.SscCaseClient.SscException;
import de.hybris.platform.core.model.user.CustomerModel;
import de.hybris.platform.core.model.user.UserModel;
import de.hybris.platform.servicelayer.user.UserService;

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
 * CASI Direct product registration (ProductRegistrationService): the consumer's registered kits in Sales and Service
 * Cloud, with warranty and Update Plan.
 *
 * GET  /occ/v2/{baseSiteId}/users/{userId}/casiproducts                  {products, unlinkedPlans, registrable, warrantyYears}
 * POST /occ/v2/{baseSiteId}/users/{userId}/casiproducts                  {serial, purchaseDate (YYYY-MM-DD), purchasedAt (store|gift|online)} -> 201 product
 * POST /occ/v2/{baseSiteId}/users/{userId}/casiproducts/{serial}/plan    {order} -> the kit with one more year of Update Plan
 * POST /occ/v2/{baseSiteId}/users/{userId}/casiproducts/fromorders       registers the kits of the consumer's orders that are
 *                                                                        not registered yet (a guest who kept their account)
 */
@Controller
@RequestMapping(value = "/{baseSiteId}/users/{userId}/casiproducts")
public class ProductRegistrationController
{
	private ProductRegistrationService productRegistrationService;
	private UserService userService;

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> overview(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId)
	{
		try
		{
			return ResponseEntity.ok(productRegistrationService.overview(customer()));
		}
		catch (final SscException e)
		{
			return error(e);
		}
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> register(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @RequestBody final Map<String, Object> request)
	{
		try
		{
			return ResponseEntity.status(HttpStatus.CREATED).body(productRegistrationService.register(customer(),
					text(request.get("serial")), text(request.get("purchaseDate")), text(request.get("purchasedAt"))));
		}
		catch (final SscException e)
		{
			return error(e);
		}
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PostMapping(value = "/{serial}/plan", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> linkPlan(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId, @PathVariable("serial") final String serial,
			@RequestBody final Map<String, Object> request)
	{
		try
		{
			final String order = text(request.get("order"));
			if (!order.matches("[0-9A-Za-z_\\-]{1,40}"))
			{
				throw new SscException(400, "Choose the order with the Update Plan");
			}
			return ResponseEntity.ok(productRegistrationService.linkPlan(customer(), serial, order));
		}
		catch (final SscException e)
		{
			return error(e);
		}
	}

	@Secured({ "ROLE_CUSTOMERGROUP", "ROLE_TRUSTED_CLIENT", "ROLE_CUSTOMERMANAGERGROUP" })
	@PostMapping(value = "/fromorders", produces = MediaType.APPLICATION_JSON_VALUE)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> fromOrders(@PathVariable("baseSiteId") final String baseSiteId,
			@PathVariable("userId") final String userId)
	{
		try
		{
			return ResponseEntity.ok(Map.of("done", productRegistrationService.registerOrders(customer())));
		}
		catch (final SscException e)
		{
			return error(e);
		}
	}

	private CustomerModel customer()
	{
		final UserModel user = userService.getCurrentUser();
		if (!(user instanceof CustomerModel) || userService.isAnonymousUser(user))
		{
			throw new SscException(403, "Sign in to register a product");
		}
		return (CustomerModel) user;
	}

	private static String text(final Object value)
	{
		return value == null ? "" : String.valueOf(value).strip();
	}

	private static ResponseEntity<Map<String, Object>> error(final SscException e)
	{
		return CustomerContext.error(e.getStatus(), "ProductRegistrationError", e.getMessage());
	}

	public void setProductRegistrationService(final ProductRegistrationService productRegistrationService)
	{
		this.productRegistrationService = productRegistrationService;
	}

	public void setUserService(final UserService userService)
	{
		this.userService = userService;
	}
}
