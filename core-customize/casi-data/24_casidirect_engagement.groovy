// CASI Direct — SAP Engagement Cloud: consumed destination for the engagement events (extension casiserviceocc,
// package com.casi.serviceocc.ec: order placed, abandoned cart, and what signed-in shoppers look at) and the cron
// job that reports abandoned carts every minute.
// One Basic credential casiEngagementCloudCredential: client ID + client secret of an Engagement Cloud API
// credential of type OIDC. THE SECRET IS NOT SET HERE: LandscapeCommander `python main.py casi credential --env <env>`
// copies it from .env (EC_CLIENT_ID / EC_CLIENT_SECRET), or enter it in Backoffice > System > API > Credentials.
// In Engagement Cloud the integration INTEGRATION with the event types casi_order_placed, casi_cart_abandoned,
// casi_cart_updated, casi_product_viewed, casi_category_viewed and casi_search must exist and be active
// (LandscapeCommander: `python main.py ec events --setup`).
// Re-runnable (finds by id / code). Run in HAC scripting with commit ON.

// The account's API host, https://<account-id>.api.cloud.sap.emarsys.net — LandscapeCommander fills it in from EC_API_BASE_URL.
def HOST = ''
// Token endpoint, business area and integration name; they override casiserviceocc's project.properties here.
def TOKEN_URL = 'https://auth.emarsys.net/oauth2/token'
def BUSINESS_AREA = 'DE'
def INTEGRATION = 'CASI Direct'
// The abandoned-cart job: every minute (Quartz cron expression)
def CRON = '0 * * * * ?'

def out = []
def byId = { String type, String id -> flexibleSearchService.search("SELECT {pk} FROM {" + type + "} WHERE {id}=?id", [id: id]).result[0] }
def byCode = { String type, String code -> flexibleSearchService.search("SELECT {pk} FROM {" + type + "} WHERE {code}=?code", [code: code]).result[0] }

if (!HOST) {
  println 'STOP: no Engagement Cloud API host: set EC_API_BASE_URL in .env (or HOST in this script).'
  return
}
def cred = byId('BasicCredential', 'casiEngagementCloudCredential')
if (!cred) {
  println 'STOP: no Basic Credential casiEngagementCloudCredential yet: set EC_CLIENT_ID / EC_CLIENT_SECRET in .env and run `python main.py casi credential --env <env>`.'
  return
}
out << 'credential casiEngagementCloudCredential (client ' + cred.username + ')'

def target = byId('DestinationTarget', 'casiEngagementCloud') ?: modelService.create('DestinationTarget')
target.id = 'casiEngagementCloud'
try { target.destinationChannel = enumerationService.getEnumerationValue('DestinationChannel', 'DEFAULT') } catch (ignored) { }
modelService.save(target)

def root = HOST.replaceAll('/+$', '')
def id = 'casiEngagementCloudDestination'
def endpoint = flexibleSearchService.search("SELECT {pk} FROM {Endpoint} WHERE {id}=?id AND {version}='v1'", [id: id + 'Endpoint']).result[0]
// id and version can only be set when the endpoint is created
if (!endpoint) { endpoint = modelService.create('Endpoint'); endpoint.id = id + 'Endpoint'; endpoint.version = 'v1' }
endpoint.name = 'SAP Engagement Cloud API (contacts, engagement events)'; endpoint.specUrl = root
modelService.save(endpoint)
def dest = flexibleSearchService.search("SELECT {pk} FROM {ConsumedDestination} WHERE {id}=?id AND {destinationTarget}=?t", [id: id, t: target]).result[0]
// id and target can only be set when the destination is created
if (!dest) { dest = modelService.create('ConsumedDestination'); dest.id = id; dest.destinationTarget = target }
dest.url = root; dest.endpoint = endpoint; dest.credential = cred; dest.active = true
dest.additionalProperties = [tokenUrl: TOKEN_URL, businessArea: BUSINESS_AREA, integration: INTEGRATION]
modelService.save(dest)
out << id + ' -> ' + root + ' (business area ' + BUSINESS_AREA + ', integration ' + INTEGRATION + ')'

// The abandoned-cart job needs the bean of this build; an older build has the destination but no job yet.
if (!de.hybris.platform.core.Registry.getCoreApplicationContext().containsBean('casiAbandonedCartJob')) {
  out << 'STOP: this build has no bean casiAbandonedCartJob yet: deploy the build with casiserviceocc\'s package ec, then run this step again.'
  println out.join('\n')
  return
}
def job = byCode('ServicelayerJob', 'casiAbandonedCartJob')
if (!job) { job = modelService.create('ServicelayerJob'); job.code = 'casiAbandonedCartJob' }
job.springId = 'casiAbandonedCartJob'
modelService.save(job)
def cron = byCode('CronJob', 'casiAbandonedCartCronJob')
if (!cron) { cron = modelService.create('CronJob'); cron.code = 'casiAbandonedCartCronJob' }
cron.job = job
cron.active = true
cron.logToDatabase = false
cron.logToFile = false
cron.sessionLanguage = commonI18NService.getLanguage('en')
modelService.save(cron)
def trigger = flexibleSearchService.search("SELECT {pk} FROM {Trigger} WHERE {cronJob}=?c", [c: cron]).result[0]
if (!trigger) { trigger = modelService.create('Trigger'); trigger.cronJob = cron }
trigger.cronExpression = CRON
trigger.active = true
modelService.save(trigger)
out << 'cron job casiAbandonedCartCronJob, trigger ' + CRON + ' (abandoned after ' +
  de.hybris.platform.util.Config.getInt('casiserviceocc.ec.cartAbandonSeconds', 60) + ' s without a change)'
println out.join('\n')
