package com.casi.serviceocc.controllers;

import com.casi.serviceocc.CustomerContext;
import com.casi.serviceocc.direct.NewsletterService;
import com.casi.serviceocc.ssc.SscCaseClient.SscException;
import de.hybris.platform.site.BaseSiteService;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * CASI Direct newsletter without an account, double opt-in (NewsletterService). Public: visitors have no token.
 *
 * POST /occ/v2/{baseSiteId}/newsletter              {"email":"...","source":"footer|checkout"}  -> 202 {"status":"PENDING"|"CONFIRMED"}
 * POST /occ/v2/{baseSiteId}/newsletter/confirm      {"token":"..."}  (the link in the mail)        -> {"status":"CONFIRMED","email":"..."}
 * POST /occ/v2/{baseSiteId}/newsletter/unsubscribe  {"token":"..."}                                -> {"status":"UNSUBSCRIBED","email":"..."}
 * The answer to subscribe is the same whether or not the address was known, so it reveals nothing about others.
 */
@Controller
@RequestMapping(value = "/{baseSiteId}/newsletter")
public class NewsletterController
{
	private NewsletterService newsletterService;
	private BaseSiteService baseSiteService;

	@PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> subscribe(@PathVariable("baseSiteId") final String baseSiteId,
			@RequestBody final Map<String, Object> request)
	{
		try
		{
			newsletterService.subscribe(baseSiteService.getCurrentBaseSite(), text(request.get("email")), text(request.get("source")));
			// Always "check your mail": a confirmed address is not told apart from a new one.
			return ResponseEntity.status(HttpStatus.ACCEPTED).body(body("PENDING", null));
		}
		catch (final SscException e)
		{
			return CustomerContext.error(e.getStatus(), "NewsletterError", e.getMessage());
		}
	}

	@PostMapping(value = "/confirm", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> confirm(@PathVariable("baseSiteId") final String baseSiteId,
			@RequestBody final Map<String, Object> request)
	{
		try
		{
			final String email = newsletterService.confirm(baseSiteService.getCurrentBaseSite(), text(request.get("token")));
			return ResponseEntity.ok(body(NewsletterService.CONFIRMED, email));
		}
		catch (final SscException e)
		{
			return CustomerContext.error(e.getStatus(), "NewsletterError", e.getMessage());
		}
	}

	@PostMapping(value = "/unsubscribe", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
	@ResponseBody
	public ResponseEntity<Map<String, Object>> unsubscribe(@PathVariable("baseSiteId") final String baseSiteId,
			@RequestBody final Map<String, Object> request)
	{
		try
		{
			final String email = newsletterService.unsubscribe(baseSiteService.getCurrentBaseSite(), text(request.get("token")));
			return ResponseEntity.ok(body(NewsletterService.UNSUBSCRIBED, email));
		}
		catch (final SscException e)
		{
			return CustomerContext.error(e.getStatus(), "NewsletterError", e.getMessage());
		}
	}

	private static Map<String, Object> body(final String status, final String email)
	{
		final Map<String, Object> body = new LinkedHashMap<>();
		body.put("status", status);
		if (email != null)
		{
			body.put("email", email);
		}
		return body;
	}

	private static String text(final Object value)
	{
		return value == null ? "" : String.valueOf(value).strip();
	}

	public void setNewsletterService(final NewsletterService newsletterService)
	{
		this.newsletterService = newsletterService;
	}

	public void setBaseSiteService(final BaseSiteService baseSiteService)
	{
		this.baseSiteService = baseSiteService;
	}
}
