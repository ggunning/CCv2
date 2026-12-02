import { NgModule } from '@angular/core';
import { BaseStorefrontModule } from '@spartacus/storefront';
import { SpartacusConfigurationModule } from './spartacus-configuration.module';
import { SpartacusFeaturesModule } from './spartacus-features.module';
import { RetailModule } from '../retail/retail.module';

@NgModule({
  declarations: [],
  // RetailModule last: its layouts and component mapping override the standard ones
  imports: [BaseStorefrontModule, SpartacusFeaturesModule, SpartacusConfigurationModule, RetailModule],
  exports: [BaseStorefrontModule],
})
export class SpartacusModule {}
