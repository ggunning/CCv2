package com.casi.serviceocc.direct;

import de.hybris.platform.commerceservices.event.RegisterEvent;
import de.hybris.platform.servicelayer.event.impl.AbstractEventListener;

import org.apache.log4j.Logger;

/**
 * CASI Direct: a customer who registers on a CASI Direct site gets their S/4 business partner, their Sales and
 * Service Cloud individual customer and their newsletter consent (ConsumerAccountService). A failure does not stop
 * the registration: the storefront and the next order repeat the set-up (POST .../users/{userId}/casiaccount).
 */
public class DirectRegisterListener extends AbstractEventListener<RegisterEvent>
{
	private static final Logger LOG = Logger.getLogger(DirectRegisterListener.class);

	private ConsumerAccountService consumerAccountService;

	@Override
	protected void onEvent(final RegisterEvent event)
	{
		if (event.getCustomer() == null || !CasiDirect.isDirectSite(event.getSite()))
		{
			return;
		}
		try
		{
			LOG.info("CASI Direct: account set-up for " + event.getCustomer().getUid() + ": "
					+ consumerAccountService.ensureAccount(event.getCustomer(), event.getSite()).get("steps"));
		}
		catch (final RuntimeException e)
		{
			LOG.warn("CASI Direct: account set-up failed for " + event.getCustomer().getUid(), e);
		}
	}

	public void setConsumerAccountService(final ConsumerAccountService consumerAccountService)
	{
		this.consumerAccountService = consumerAccountService;
	}
}
