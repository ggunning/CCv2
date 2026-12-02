package com.casi.serviceocc.direct;

import de.hybris.platform.basecommerce.model.site.BaseSiteModel;
import de.hybris.platform.store.BaseStoreModel;
import de.hybris.platform.util.Config;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Settings of CASI Direct, the B2C shop (properties casiserviceocc.direct.*, see project.properties).
 * Everything CASI Direct does is limited to the sites and stores named here, so the B2B shop is untouched.
 */
public final class CasiDirect
{
	public static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+\\-]{1,64}@[A-Za-z0-9.\\-]{1,180}\\.[A-Za-z]{2,24}");
	public static final Pattern CUSTOMER_NUMBER = Pattern.compile("[0-9A-Za-z]{1,10}");
	/** The S/4 business partner API (API_BUSINESS_PARTNER service root), shared with the company registration. */
	public static final String BP_DESTINATION = "casiBusinessPartnerDestination";

	private CasiDirect()
	{
	}

	public static boolean isDirectSite(final BaseSiteModel site)
	{
		return site != null && list("casiserviceocc.direct.sites", "casidirect").contains(site.getUid());
	}

	public static boolean isDirectStore(final BaseStoreModel store)
	{
		return store != null && list("casiserviceocc.direct.stores", "casidirect").contains(store.getUid());
	}

	/** S/4 one-time customer (account group CPD): the sold-to party of guest orders. */
	public static String oneTimeCustomer()
	{
		return setting("oneTimeCustomer", "");
	}

	/** S/4 customer whose sales-area data (terms, Incoterms, tax classification ...) a new consumer gets. */
	public static String referenceCustomer()
	{
		return setting("referenceCustomer", "1000002");
	}

	public static String salesOrganization()
	{
		return Config.getString("casiserviceocc.registration.salesOrganization", "DE10");
	}

	public static String distributionChannel()
	{
		return Config.getString("casiserviceocc.registration.distributionChannel", "10");
	}

	public static String division()
	{
		return Config.getString("casiserviceocc.registration.division", "10");
	}

	/**
	 * Time zone of the shop's calendar (casiserviceocc.direct.timeZone, default Europe/Berlin). Calendar days such as a
	 * purchase date belong to the shopper's day, not to UTC: between midnight and 01:00 (02:00 in summer) German time,
	 * UTC still has yesterday's date.
	 */
	public static ZoneId zone()
	{
		try
		{
			return ZoneId.of(setting("timeZone", "Europe/Berlin"));
		}
		catch (final DateTimeException e)
		{
			return ZoneId.of("Europe/Berlin");
		}
	}

	/** Today in the shop's time zone. */
	public static LocalDate today()
	{
		return LocalDate.now(zone());
	}

	public static String setting(final String name, final String fallback)
	{
		final String value = Config.getString("casiserviceocc.direct." + name, fallback);
		return value == null || value.isBlank() ? fallback : value.trim();
	}

	public static String normalizeEmail(final String email)
	{
		return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
	}

	/** S/4 OData string literal: single quotes doubled, then percent-encoded by the caller. */
	public static String literal(final String value)
	{
		return "'" + (value == null ? "" : value.replace("'", "''")) + "'";
	}

	/** Cut to S/4's field length. */
	public static String cut(final String value, final int max)
	{
		final String text = value == null ? "" : value.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").strip();
		return text.length() > max ? text.substring(0, max) : text;
	}

	private static Set<String> list(final String key, final String fallback)
	{
		return Arrays.stream(Config.getString(key, fallback).split(",")).map(String::trim).filter(s -> !s.isEmpty())
				.collect(Collectors.toSet());
	}
}
