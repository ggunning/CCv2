package com.casi.serviceocc.direct;

import com.casi.serviceocc.ec.EngagementEvents;
import de.hybris.platform.core.model.order.OrderModel;
import de.hybris.platform.order.events.SubmitOrderEvent;
import de.hybris.platform.servicelayer.event.impl.AbstractEventListener;

/**
 * CASI Direct: when Commerce submits an order of a CASI Direct store, it goes to S/4 (DirectOrderExporter)
 * and Engagement Cloud hears about it (event casi_order_placed, when that system is connected).
 * Other stores are ignored; the B2B shop keeps SAP S/4HANA Order Management.
 */
public class DirectSubmitOrderListener extends AbstractEventListener<SubmitOrderEvent>
{
	private static final org.apache.log4j.Logger LOG = org.apache.log4j.Logger.getLogger(DirectSubmitOrderListener.class);

	private DirectOrderExporter orderExporter;
	private EngagementEvents engagementEvents;

	@Override
	protected void onEvent(final SubmitOrderEvent event)
	{
		final OrderModel order = event.getOrder();
		if (order != null && CasiDirect.isDirectStore(order.getStore()))
		{
			try
			{
				// first, and in the background: marketing must neither wait for S/4 nor hold the order up
				engagementEvents.orderPlaced(order);
			}
			catch (final RuntimeException e)
			{
				LOG.warn("CASI Direct: order " + order.getCode() + " not reported to Engagement Cloud: " + e.getMessage());
			}
			orderExporter.export(order);
		}
	}

	public void setEngagementEvents(final EngagementEvents engagementEvents)
	{
		this.engagementEvents = engagementEvents;
	}

	public void setOrderExporter(final DirectOrderExporter orderExporter)
	{
		this.orderExporter = orderExporter;
	}
}
