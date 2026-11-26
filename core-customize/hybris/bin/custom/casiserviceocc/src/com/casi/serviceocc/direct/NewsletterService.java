package com.casi.serviceocc.direct;

import com.casi.serviceocc.model.CasiNewsletterSubscriptionModel;
import com.casi.serviceocc.ssc.SscCaseClient.SscException;
import de.hybris.platform.acceleratorservices.urlresolver.SiteBaseUrlResolutionService;
import de.hybris.platform.basecommerce.model.site.BaseSiteModel;
import de.hybris.platform.commerceservices.consent.CommerceConsentService;
import de.hybris.platform.commerceservices.enums.CustomerType;
import de.hybris.platform.commerceservices.model.consent.ConsentTemplateModel;
import de.hybris.platform.core.model.user.CustomerModel;
import de.hybris.platform.core.model.user.UserModel;
import de.hybris.platform.search.restriction.SearchRestrictionService;
import de.hybris.platform.servicelayer.model.ModelService;
import de.hybris.platform.servicelayer.search.FlexibleSearchQuery;
import de.hybris.platform.servicelayer.search.FlexibleSearchService;
import de.hybris.platform.servicelayer.session.SessionExecutionBody;
import de.hybris.platform.servicelayer.session.SessionService;
import de.hybris.platform.servicelayer.user.UserService;
import de.hybris.platform.util.Config;
import de.hybris.platform.util.mail.MailUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.apache.commons.mail2.core.EmailException;
import org.apache.commons.mail2.jakarta.Email;
import org.apache.commons.mail2.jakarta.HtmlEmail;
import org.apache.log4j.Logger;

/**
 * CASI Direct newsletter without an account, with double opt-in:
 *  subscribe   -> CasiNewsletterSubscription PENDING + a mail with a confirmation link (the storefront page
 *                 /newsletter/confirm?token=..., which calls confirm)
 *  confirm     -> CONFIRMED; when the address already has an account, it becomes the consent at once
 *  unsubscribe -> UNSUBSCRIBED (link in the mail)
 *  attachToCustomer (registration, guest upgrade) -> a CONFIRMED subscription of the same address becomes the
 *                 customer's consent MARKETING_NEWSLETTER (Commerce's own consent; My Account > Consent Management).
 * The links point to the site's storefront: property website.{site}.https, as for Commerce's own mails.
 * Runs as admin without search restrictions: visitors are anonymous.
 */
public class NewsletterService
{
	private static final Logger LOG = Logger.getLogger(NewsletterService.class);
	public static final String PENDING = "PENDING";
	public static final String CONFIRMED = "CONFIRMED";
	public static final String UNSUBSCRIBED = "UNSUBSCRIBED";
	private static final long RESEND_MILLIS = 10 * 60 * 1000L;
	private static final SecureRandom RANDOM = new SecureRandom();

	private ModelService modelService;
	private FlexibleSearchService flexibleSearchService;
	private UserService userService;
	private SessionService sessionService;
	private SearchRestrictionService searchRestrictionService;
	private CommerceConsentService commerceConsentService;
	private SiteBaseUrlResolutionService siteBaseUrlResolutionService;

	/** Asks for the newsletter; returns PENDING or CONFIRMED (nothing to do). The mail is sent at most every ten minutes. */
	public String subscribe(final BaseSiteModel site, final String rawEmail, final String source)
	{
		final String email = CasiDirect.normalizeEmail(rawEmail);
		if (!CasiDirect.EMAIL.matcher(email).matches())
		{
			throw new SscException(400, "Check the email address");
		}
		if (!CasiDirect.isDirectSite(site))
		{
			throw new SscException(404, "This shop has no newsletter");
		}
		return asAdmin(() -> {
			CasiNewsletterSubscriptionModel subscription = find(site, email);
			if (subscription != null && CONFIRMED.equals(subscription.getStatus()))
			{
				return CONFIRMED;
			}
			if (subscription != null && PENDING.equals(subscription.getStatus()) && subscription.getRequestedAt() != null
					&& System.currentTimeMillis() - subscription.getRequestedAt().getTime() < RESEND_MILLIS)
			{
				return PENDING;
			}
			if (subscription == null)
			{
				subscription = modelService.create(CasiNewsletterSubscriptionModel.class);
				subscription.setEmail(email);
				subscription.setSite(site);
			}
			final ConsentTemplateModel template = template(site);
			subscription.setStatus(PENDING);
			subscription.setToken(token());
			subscription.setSource(CasiDirect.cut(source, 30));
			subscription.setRequestedAt(new Date());
			subscription.setConsentTemplateId(template == null ? null : template.getId());
			subscription.setConsentTemplateVersion(template == null ? null : template.getVersion());
			modelService.save(subscription);
			sendConfirmation(site, subscription, template);
			return PENDING;
		});
	}

	/** Confirms with the token from the mail; returns the email address. */
	public String confirm(final BaseSiteModel site, final String token)
	{
		return asAdmin(() -> {
			final CasiNewsletterSubscriptionModel subscription = byToken(site, token);
			if (!CONFIRMED.equals(subscription.getStatus()))
			{
				subscription.setStatus(CONFIRMED);
				subscription.setConfirmedAt(new Date());
				modelService.save(subscription);
			}
			// An address that has an account: the subscription becomes its consent now.
			if (userService.isUserExisting(subscription.getEmail()))
			{
				final UserModel user = userService.getUserForUID(subscription.getEmail());
				if (user instanceof CustomerModel && !CustomerType.GUEST.equals(((CustomerModel) user).getType()))
				{
					attach((CustomerModel) user, site, subscription);
				}
			}
			return subscription.getEmail();
		});
	}

	/** Ends the subscription with the token from the mail; returns the email address. */
	public String unsubscribe(final BaseSiteModel site, final String token)
	{
		return asAdmin(() -> {
			final CasiNewsletterSubscriptionModel subscription = byToken(site, token);
			subscription.setStatus(UNSUBSCRIBED);
			subscription.setUnsubscribedAt(new Date());
			modelService.save(subscription);
			return subscription.getEmail();
		});
	}

	/**
	 * A confirmed subscription with the customer's address becomes their consent. Returns what was done, in words,
	 * or null when there was nothing to do.
	 */
	public String attachToCustomer(final CustomerModel customer, final BaseSiteModel site)
	{
		final String email = ConsumerAccountService.email(customer);
		return asAdmin(() -> {
			final CasiNewsletterSubscriptionModel subscription = find(site, email);
			if (subscription == null || !CONFIRMED.equals(subscription.getStatus()) || customer.equals(subscription.getCustomer()))
			{
				return null;
			}
			return attach(customer, site, subscription);
		});
	}

	private String attach(final CustomerModel customer, final BaseSiteModel site, final CasiNewsletterSubscriptionModel subscription)
	{
		final ConsentTemplateModel template = template(site);
		if (template == null)
		{
			return "Newsletter subscription kept: the site has no consent template " + templateId();
		}
		if (commerceConsentService.getActiveConsent(customer, template) == null)
		{
			commerceConsentService.giveConsent(customer, template);
		}
		subscription.setCustomer(customer);
		modelService.save(subscription);
		return "Newsletter subscription is now the consent " + template.getId();
	}

	private void sendConfirmation(final BaseSiteModel site, final CasiNewsletterSubscriptionModel subscription,
			final ConsentTemplateModel template)
	{
		final String confirm = link(site, "/newsletter/confirm", subscription.getToken());
		final String unsubscribe = link(site, "/newsletter/unsubscribe", subscription.getToken());
		final String shop = CasiDirect.setting("shopName", "CASI Direct");
		final String text = template != null && template.getDescription() != null ? template.getDescription()
				: "We will send you news and offers by email. You can unsubscribe at any time.";
		try
		{
			final Email mail = MailUtils.getPreConfiguredEmail();
			mail.addTo(subscription.getEmail());
			mail.setSubject("Please confirm your " + shop + " newsletter");
			final String plain = "Hello,\n\nplease confirm that you want the " + shop + " newsletter:\n" + confirm + "\n\n" + text
					+ "\n\nIf you did not ask for it, ignore this mail: without your confirmation nothing is sent.\n"
					+ "Unsubscribe: " + unsubscribe + "\n";
			if (mail instanceof HtmlEmail)
			{
				((HtmlEmail) mail).setHtmlMsg("<p>Hello,</p><p>please confirm that you want the " + html(shop) + " newsletter:</p>"
						+ "<p><a href=\"" + html(confirm) + "\">Confirm my subscription</a></p><p>" + html(text) + "</p>"
						+ "<p>If you did not ask for it, ignore this mail: without your confirmation nothing is sent.</p>"
						+ "<p><a href=\"" + html(unsubscribe) + "\">Unsubscribe</a></p>");
				((HtmlEmail) mail).setTextMsg(plain);
			}
			else
			{
				mail.setMsg(plain);
			}
			mail.send();
		}
		catch (final EmailException e)
		{
			LOG.warn("CASI Direct: newsletter confirmation not sent", e);
			throw new SscException(502, "We could not send the confirmation mail. Please try again later");
		}
	}

	/**
	 * Link into the storefront: website.{site}.https when set (as for Commerce's own mails), otherwise
	 * https://{site}.{environment domain}/{site}/en/EUR, the JS storefront endpoint named after the site, with the
	 * environment domain taken from ccv2.services.api.url.0 (api.{domain}); so no host is written down anywhere.
	 */
	private String link(final BaseSiteModel site, final String path, final String token)
	{
		String url = null;
		try
		{
			url = siteBaseUrlResolutionService.getWebsiteUrlForSite(site, true, path);
		}
		catch (final RuntimeException e)
		{
			LOG.debug("No website URL for " + site.getUid(), e);
		}
		if (url == null || url.isBlank())
		{
			final String api = Config.getString("ccv2.services.api.url.0", "").replaceFirst("^https?://", "");
			final String host = api.contains("/") ? api.substring(0, api.indexOf('/')) : api;
			if (!host.contains("."))
			{
				throw new SscException(503, "The shop's address is not configured (website." + site.getUid() + ".https)");
			}
			url = "https://" + site.getUid() + host.substring(host.indexOf('.')) + "/" + site.getUid() + "/en/EUR" + path;
		}
		return url + (url.contains("?") ? "&" : "?") + "token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
	}

	private ConsentTemplateModel template(final BaseSiteModel site)
	{
		try
		{
			return commerceConsentService.getLatestConsentTemplate(templateId(), site);
		}
		catch (final RuntimeException e)
		{
			return null;
		}
	}

	private static String templateId()
	{
		return CasiDirect.setting("consentTemplate", "MARKETING_NEWSLETTER");
	}

	private CasiNewsletterSubscriptionModel find(final BaseSiteModel site, final String email)
	{
		final FlexibleSearchQuery query = new FlexibleSearchQuery(
				"SELECT {pk} FROM {CasiNewsletterSubscription} WHERE {email} = ?email AND {site} = ?site");
		query.addQueryParameters(Map.of("email", email, "site", site));
		final List<CasiNewsletterSubscriptionModel> result = flexibleSearchService.<CasiNewsletterSubscriptionModel> search(query).getResult();
		return result.isEmpty() ? null : result.get(0);
	}

	private CasiNewsletterSubscriptionModel byToken(final BaseSiteModel site, final String token)
	{
		if (token == null || token.length() < 20 || token.length() > 100)
		{
			throw new SscException(404, "This link is not valid");
		}
		final FlexibleSearchQuery query = new FlexibleSearchQuery(
				"SELECT {pk} FROM {CasiNewsletterSubscription} WHERE {token} = ?token AND {site} = ?site");
		query.addQueryParameters(Map.of("token", token, "site", site));
		final List<CasiNewsletterSubscriptionModel> result = flexibleSearchService.<CasiNewsletterSubscriptionModel> search(query).getResult();
		if (result.isEmpty())
		{
			throw new SscException(404, "This link is not valid");
		}
		return result.get(0);
	}

	private static String token()
	{
		final byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	private static String html(final String text)
	{
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
	}

	@SuppressWarnings("unchecked")
	private <T> T asAdmin(final Supplier<T> body)
	{
		return (T) sessionService.executeInLocalView(new SessionExecutionBody()
		{
			@Override
			public Object execute()
			{
				searchRestrictionService.disableSearchRestrictions();
				return body.get();
			}
		}, userService.getAdminUser());
	}

	public void setModelService(final ModelService modelService)
	{
		this.modelService = modelService;
	}

	public void setFlexibleSearchService(final FlexibleSearchService flexibleSearchService)
	{
		this.flexibleSearchService = flexibleSearchService;
	}

	public void setUserService(final UserService userService)
	{
		this.userService = userService;
	}

	public void setSessionService(final SessionService sessionService)
	{
		this.sessionService = sessionService;
	}

	public void setSearchRestrictionService(final SearchRestrictionService searchRestrictionService)
	{
		this.searchRestrictionService = searchRestrictionService;
	}

	public void setCommerceConsentService(final CommerceConsentService commerceConsentService)
	{
		this.commerceConsentService = commerceConsentService;
	}

	public void setSiteBaseUrlResolutionService(final SiteBaseUrlResolutionService siteBaseUrlResolutionService)
	{
		this.siteBaseUrlResolutionService = siteBaseUrlResolutionService;
	}
}
