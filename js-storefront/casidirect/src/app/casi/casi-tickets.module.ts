import { NgModule } from '@angular/core';
import { AuthGuard, CmsConfig, OccConfig, provideConfig } from '@spartacus/core';
import { CasiServiceHubComponent } from './service-hub/service-hub.component';

/**
 * CASI Direct's customer self-service: service tickets (cases in SAP Sales and Service Cloud, on the consumer's
 * individual customer) and documents from SAP S/4HANA (invoices and returns, found through the consumer's orders),
 * through the OCC endpoints of the casiserviceocc extension. Same components as the B2B CASI Shop.
 *
 * The page is My Account > Customer Service (/my-account/support-tickets), CMS flex component
 * "SupportTicketHistoryComponent"; Commerce's own tickets (@spartacus/customer-ticketing) are not part of this
 * storefront. A flex component "CasiServiceHubComponent" shows the same on any other page.
 * Unlike the B2B shop: no approval banner (consumers are not approved) and no company registration
 * (consumers use Commerce's own registration).
 */
@NgModule({
  providers: [
    provideConfig(<CmsConfig>{
      cmsComponents: {
        SupportTicketHistoryComponent: {
          component: CasiServiceHubComponent,
          guards: [AuthGuard],
        },
        CasiServiceHubComponent: {
          component: CasiServiceHubComponent,
          guards: [AuthGuard],
        },
      },
    }),
    provideConfig(<OccConfig>{
      backend: {
        occ: {
          endpoints: {
            casiSscTickets: 'users/${userId}/ssctickets',
            casiSscTicket: 'users/${userId}/ssctickets/${ticketCode}',
            casiSscTicketMessages: 'users/${userId}/ssctickets/${ticketCode}/messages',
            casiSscTicketStatus: 'users/${userId}/ssctickets/${ticketCode}/status',
            casiSelfService: 'users/${userId}/selfservice',
            casiSelfServiceKind: 'users/${userId}/selfservice/${kind}',
          },
        },
      },
    }),
  ],
})
export class CasiTicketsModule {}
