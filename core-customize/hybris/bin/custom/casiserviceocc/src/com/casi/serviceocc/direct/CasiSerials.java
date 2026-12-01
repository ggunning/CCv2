package com.casi.serviceocc.direct;

import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Serial numbers of the CASI Direct products that can be registered, as printed in the box:
 * {@code CASI-<prefix>-XXXX-XXXC}, prefix = the product (SK Starter Kit, KP Kit + Plan; setting
 * casiserviceocc.direct.registrable), eight random characters of Crockford's base 32 (no I, L, O, U) and a check
 * character over prefix and body, so typos are caught before anything is looked up.
 * BE6 has no serial number management: Commerce makes a serial for each kit when the order is sent to S/4.
 * LandscapeCommander casi/serials.py computes the same check character (demo serials for boxes "bought in a store").
 */
public final class CasiSerials
{
	private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
	private static final Pattern SERIAL = Pattern.compile("CASI-([A-Z]{2})-([0-9A-Z]{4})-([0-9A-Z]{3})([0-9A-Z])");
	private static final SecureRandom RANDOM = new SecureRandom();

	private CasiSerials()
	{
	}

	/** Product code -> serial prefix, e.g. CASI-D-STARTER -> SK (setting "registrable", "CODE:PREFIX,..."). */
	public static Map<String, String> registrable()
	{
		final Map<String, String> byProduct = new LinkedHashMap<>();
		for (final String pair : CasiDirect.setting("registrable", "CASI-D-STARTER:SK,CASI-D-BUNDLE:KP").split(","))
		{
			final String[] parts = pair.trim().split(":");
			if (parts.length == 2 && !parts[0].isBlank() && parts[1].trim().matches("[A-Z]{2}"))
			{
				byProduct.put(parts[0].trim(), parts[1].trim());
			}
		}
		return byProduct;
	}

	/** A new serial for this product, or null when the product is not registrable. */
	public static String generate(final String productCode)
	{
		final String prefix = registrable().get(productCode);
		if (prefix == null)
		{
			return null;
		}
		final StringBuilder body = new StringBuilder(7);
		for (int i = 0; i < 7; i++)
		{
			body.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		final String plain = body.toString();
		return "CASI-" + prefix + "-" + plain.substring(0, 4) + "-" + plain.substring(4) + check(prefix + plain);
	}

	/** Upper-cases, trims and puts the dashes back ("casi sk 7k4q92x d" -> "CASI-SK-7K4Q-92XD"); "" for junk. */
	public static String normalize(final String serial)
	{
		if (serial == null)
		{
			return "";
		}
		String plain = serial.toUpperCase(Locale.ROOT).replaceAll("[^0-9A-Z]", "");
		// Crockford: O reads as 0, I and L as 1
		if (plain.startsWith("CASI"))
		{
			plain = plain.substring(4);
		}
		if (plain.length() != 10)
		{
			return "";
		}
		final String body = plain.substring(2).replace('O', '0').replace('I', '1').replace('L', '1');
		return "CASI-" + plain.substring(0, 2) + "-" + body.substring(0, 4) + "-" + body.substring(4);
	}

	/** The product code this serial belongs to, or null when it is malformed, has a wrong check character or an unknown prefix. */
	public static String productFor(final String serial)
	{
		final Matcher m = SERIAL.matcher(normalize(serial));
		if (!m.matches())
		{
			return null;
		}
		final String prefix = m.group(1);
		final String plain = m.group(2) + m.group(3);
		if (plain.chars().anyMatch(c -> ALPHABET.indexOf(c) < 0) || check(prefix + plain) != m.group(4).charAt(0))
		{
			return null;
		}
		return registrable().entrySet().stream().filter(e -> e.getValue().equals(prefix)).map(Map.Entry::getKey).findFirst().orElse(null);
	}

	/** Weighted sum mod 32 over the characters' values (letters of the prefix count by their alphabet position). */
	static char check(final String text)
	{
		int sum = 0;
		for (int i = 0; i < text.length(); i++)
		{
			final int value = Math.max(0, ALPHABET.indexOf(text.charAt(i)));
			sum += value * (i + 1);
		}
		return ALPHABET.charAt(sum % ALPHABET.length());
	}
}
