package com.casi.serviceocc.direct;

import de.hybris.platform.core.model.order.OrderModel;
import de.hybris.platform.order.events.SubmitOrderEvent;
import de.hybris.platform.servicelayer.event.impl.AbstractEventListener;

/**
 * CASI Direct: when Commerce submits an order of a CASI Direct store, it goes to S/4 (DirectOrderExporter).
 * Other stores are ignored; the B2B shop keeps SAP S/4HANA Order Management.
 */
public class DirectSubmitOrderListener extends AbstractEventListener<SubmitOrderEvent>
{
	private DirectOrderExporter orderExporter;

	@Override
	protected void onEvent(final SubmitOrderEvent event)
	{
		final OrderModel order = event.getOrder();
		if (order != null && CasiDirect.isDirectStore(order.getStore()))
		{
			orderExporter.export(order);
		}
	}

	public void setOrderExporter(final DirectOrderExporter orderExporter)
	{
		this.orderExporter = orderExporter;
	}
}
