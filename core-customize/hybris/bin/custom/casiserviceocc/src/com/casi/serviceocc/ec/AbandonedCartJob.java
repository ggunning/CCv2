package com.casi.serviceocc.ec;

import de.hybris.platform.core.model.order.CartModel;
import de.hybris.platform.cronjob.enums.CronJobResult;
import de.hybris.platform.cronjob.enums.CronJobStatus;
import de.hybris.platform.cronjob.model.CronJobModel;
import de.hybris.platform.servicelayer.cronjob.AbstractJobPerformable;
import de.hybris.platform.servicelayer.cronjob.PerformResult;

import org.apache.log4j.Logger;

/**
 * CASI Direct: reports carts nobody touched for casiserviceocc.ec.cartAbandonSeconds to Engagement Cloud
 * (event casi_cart_abandoned). Runs every minute as cron job casiAbandonedCartCronJob, which
 * casi-data/24_casidirect_engagement.groovy creates. Each state of a cart is reported once.
 */
public class AbandonedCartJob extends AbstractJobPerformable<CronJobModel>
{
	private static final Logger LOG = Logger.getLogger(AbandonedCartJob.class);

	private EngagementEvents engagementEvents;

	@Override
	public PerformResult perform(final CronJobModel cronJob)
	{
		int reported = 0;
		for (final CartModel cart : engagementEvents.idleCarts())
		{
			try
			{
				if (engagementEvents.cartAbandoned(cart))
				{
					reported++;
				}
			}
			catch (final RuntimeException e)
			{
				LOG.warn("CASI abandoned cart " + cart.getCode() + " not reported: " + e.getMessage());
			}
		}
		if (reported > 0)
		{
			LOG.info("CASI abandoned carts reported to Engagement Cloud: " + reported);
		}
		return new PerformResult(CronJobResult.SUCCESS, CronJobStatus.FINISHED);
	}

	public void setEngagementEvents(final EngagementEvents engagementEvents)
	{
		this.engagementEvents = engagementEvents;
	}
}
