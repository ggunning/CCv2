// CASI Direct (B2C) 20: SAP base store configuration of store casidirect, with SAP S/4HANA Order Management OFF.
//
// Why off: in synchronous mode (what the B2B store casi uses) S/4HANA Order Management creates the order in S/4
// and keeps NO order in Commerce (d1 has 0 casi orders although the shop placed many), and it reads order history
// from S/4 by sold-to party. For CASI Direct that would lose guest orders (sold-to = the one-time customer, shared
// by all guests) and show every guest's orders to everyone. So Commerce keeps the order, and casiserviceocc's
// DirectOrderExporter sends it to S/4 on SubmitOrderEvent (one-time customer + order addresses for guests, the
// consumer's own business partner otherwise). See casiserviceocc project.properties, casiserviceocc.direct.*.
//
// The store still gets a configuration with everything off, so SAP's Commerce hooks (pricing, availability,
// order history) find one and leave the store alone instead of falling back to defaults. The reference customer
// is the one-time customer, the sold-to that SAP's own code would use for anyone who is not a B2B buyer.
// Re-runnable. Run in HAC scripting with commit ON, after 18.

def NAME = 'casidirectS4Configuration'
def STORE = 'casidirect'
def ONE_TIME_CUSTOMER = '1000029'   // BE6 "CASI Direct One-Time Customer" (account group CPD)
def EN = Locale.ENGLISH
def out = []

def store = baseStoreService.getBaseStoreForUid(STORE)
if (!store) { println 'STOP: store ' + STORE + ' missing: run 18_casidirect_store.impex first'; return }

def cfg = flexibleSearchService.search("SELECT {pk} FROM {SAPConfiguration} WHERE {core_name}=?n", [n: NAME]).result[0] ?: modelService.create('SAPConfiguration')
cfg.core_name = NAME
cfg.sapcommon_transactionType = 'OR'
cfg.sapcommon_referenceCustomer = ONE_TIME_CUSTOMER
cfg.sapcommon_salesOrganization = 'DE10'
cfg.sapcommon_distributionChannel = '10'
cfg.sapcommon_division = '10'
// SAP S/4HANA Order Management: everything off (see above)
cfg.saps4synchronousorderandhistoryenabled = false
cfg.saps4synchronousorderhistoryenabled = false
cfg.saps4omcatalogpricing = false
cfg.saps4omcartpricing = false
cfg.saps4omcacheprice = false
cfg.saps4omatpcheckactive = false
cfg.saps4omcreditcheckactive = false
cfg.sapS4OrderSubsequentDocumentsActive = false
cfg.sapS4OrderAttachmentsActive = false
cfg.setSoldToPartnerFunctionCode('SP', EN)
cfg.setShipToPartnerFunctionCode('SH', EN)
cfg.setBillToPartnerFunctionCode('BP', EN)
modelService.save(cfg)
out << 'SAPConfiguration ' + NAME + ' saved (S/4HANA Order Management off, reference customer ' + ONE_TIME_CUSTOMER + ')'

store.SAPConfiguration = cfg
// Invoices come from casiserviceocc's self-service (found through the consumer's orders), not from S/4OM.
store.sapInvoiceEnabled = false
modelService.save(store)
out << 'store ' + STORE + ' -> ' + store.SAPConfiguration.core_name + ', SAP invoices ' + store.sapInvoiceEnabled

// What casiserviceocc will use (read from the running node's properties)
def p = { k -> de.hybris.platform.util.Config.getParameter(k) ?: '(not set)' }
out << 'casiserviceocc.direct: sites=' + p('casiserviceocc.direct.sites') + ', stores=' + p('casiserviceocc.direct.stores') +
       ', oneTimeCustomer=' + p('casiserviceocc.direct.oneTimeCustomer') + ', referenceCustomer=' + p('casiserviceocc.direct.referenceCustomer')
if (p('casiserviceocc.direct.oneTimeCustomer') != ONE_TIME_CUSTOMER) {
  out << 'NOTE: the deployed casiserviceocc has another one-time customer (or none yet: build not deployed)'
}
println out.join('\n')
