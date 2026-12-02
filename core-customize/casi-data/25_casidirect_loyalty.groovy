// CASI Direct — loyalty on SAP Customer Loyalty Management (CLM): the consumed destination the extension casiserviceocc
// (package com.casi.serviceocc.clm) calls, and the My wallet page.
//  1. Consumed destination casiLoyaltyDestination: URL = the regional API gateway (no tenant label), one Basic
//     credential casiLoyaltyCredential = client ID + client secret of the CLM API client. THE SECRET IS NOT SET HERE:
//     LandscapeCommander `python main.py casi credential --env <env>` copies it from .env (CLM_CLIENT_ID /
//     CLM_CLIENT_SECRET), or enter it in Backoffice > System > API > Credentials.
//     Its additional properties carry the workspace (IDs below) and "features": what the shop offers. Change
//     "features" in Backoffice to switch something on; no deployment needed. See casiserviceocc's project.properties.
//  2. /my-account/wallet (AccountPageTemplate, BodyContent: CMS flex component CasiMyWalletComponent) and
//     "My wallet" in the My Account menu, after My products.
// A consumer gets the wallet when they register (ConsumerAccountService); consumers from before:
// `python main.py clm backfill --env <env>`, or they press "Join" in My wallet.
// Re-runnable (finds by id / uid). Run in HAC scripting with commit ON.

import de.hybris.platform.cms2.model.contents.components.CMSFlexComponentModel
import de.hybris.platform.cms2.model.contents.components.CMSLinkComponentModel
import de.hybris.platform.cms2.model.contents.contentslot.ContentSlotModel
import de.hybris.platform.cms2.model.navigation.CMSNavigationEntryModel
import de.hybris.platform.cms2.model.navigation.CMSNavigationNodeModel
import de.hybris.platform.cms2.model.pages.ContentPageModel
import de.hybris.platform.cms2.model.relations.ContentSlotForPageModel

// LandscapeCommander fills these in: the CLM_* keys of .env, and the region, brand, club and store it looks up in
// the workspace (the store "CASI Direct online shop" is created there when it is missing).
def HOST = ''
def TOKEN_URL = ''
def TOKEN_RESOURCE = ''
def WORKSPACE_ID = ''
def REGION_ID = ''
def BRAND_ID = ''
def CLUB_ID = ''
def STORE_ID = ''
// What the shop offers when the destination is created. An existing destination keeps its own list.
def FEATURES = 'wallet,points,benefits'
def CONTENT_CATALOG = 'casidirectContentCatalog'

def EN = Locale.ENGLISH
def out = []
def byId = { String type, String id -> flexibleSearchService.search("SELECT {pk} FROM {" + type + "} WHERE {id}=?id", [id: id]).result[0] }

// 1. destination -----------------------------------------------------------------------------------
if (!HOST || !TOKEN_URL || !WORKSPACE_ID || !REGION_ID) {
  println 'STOP: no Customer Loyalty Management workspace: set the CLM_* keys in .env and run this step through LandscapeCommander (or fill in HOST, TOKEN_URL, WORKSPACE_ID, REGION_ID here).'
  return
}
def cred = byId('BasicCredential', 'casiLoyaltyCredential')
if (!cred) {
  println 'STOP: no Basic Credential casiLoyaltyCredential yet: set CLM_CLIENT_ID / CLM_CLIENT_SECRET in .env and run `python main.py casi credential --env <env>`.'
  return
}
out << 'credential casiLoyaltyCredential (client ' + cred.username + ')'

def target = byId('DestinationTarget', 'casiLoyalty') ?: modelService.create('DestinationTarget')
target.id = 'casiLoyalty'
try { target.destinationChannel = enumerationService.getEnumerationValue('DestinationChannel', 'DEFAULT') } catch (ignored) { }
modelService.save(target)

def root = HOST.replaceAll('/+$', '')
def id = 'casiLoyaltyDestination'
def endpoint = flexibleSearchService.search("SELECT {pk} FROM {Endpoint} WHERE {id}=?id AND {version}='v1'", [id: id + 'Endpoint']).result[0]
// id and version can only be set when the endpoint is created
if (!endpoint) { endpoint = modelService.create('Endpoint'); endpoint.id = id + 'Endpoint'; endpoint.version = 'v1' }
endpoint.name = 'SAP Customer Loyalty Management API (wallets, clubs, points, payment cards)'; endpoint.specUrl = root
modelService.save(endpoint)
def dest = flexibleSearchService.search("SELECT {pk} FROM {ConsumedDestination} WHERE {id}=?id AND {destinationTarget}=?t", [id: id, t: target]).result[0]
// id and target can only be set when the destination is created
if (!dest) { dest = modelService.create('ConsumedDestination'); dest.id = id; dest.destinationTarget = target }
def before = dest.additionalProperties ?: [:]
dest.url = root; dest.endpoint = endpoint; dest.credential = cred; dest.active = true
// what someone switched on in Backoffice stays: features and registrationConsents are only set the first time
def props = [tokenUrl: TOKEN_URL, tokenResource: TOKEN_RESOURCE, workspaceId: WORKSPACE_ID, regionId: REGION_ID,
             brandId: BRAND_ID, clubId: CLUB_ID, storeId: STORE_ID, features: before.features ?: FEATURES]
if (before.registrationConsents) { props.registrationConsents = before.registrationConsents }
dest.additionalProperties = props
modelService.save(dest)
out << id + ' -> ' + root + ' (workspace ' + WORKSPACE_ID + ', features ' + props.features + ')'

// 2. My wallet page --------------------------------------------------------------------------------
def cv = catalogVersionService.getCatalogVersion(CONTENT_CATALOG, 'Online')
def find = { String type, String uid -> flexibleSearchService.search("SELECT {pk} FROM {" + type + "} WHERE {uid}=?u AND {catalogVersion}=?cv", [u: uid, cv: cv]).result[0] }
def upsert = { Class cls, String type, String uid, Closure fill ->
  def item = find(type, uid) ?: modelService.create(cls)
  item.uid = uid; item.catalogVersion = cv
  fill(item); modelService.save(item); item
}
def accountTemplate = find('PageTemplate', 'AccountPageTemplate')
if (!accountTemplate) { println out.join('\n'); println 'STOP: no AccountPageTemplate in ' + CONTENT_CATALOG + ': run the content clone first'; return }
def title = 'My wallet'
def comp = upsert(CMSFlexComponentModel, 'CMSFlexComponent', 'CasiMyWalletComponent') { c -> c.name = title; c.flexType = 'CasiMyWalletComponent' }
def page = upsert(ContentPageModel, 'ContentPage', 'casidirectMyWalletPage') { p ->
  p.name = title; p.setTitle(title, EN); p.label = '/my-account/wallet'; p.masterTemplate = accountTemplate; p.defaultPage = true
  p.approvalStatus = de.hybris.platform.cms2.enums.CmsApprovalStatus.APPROVED
}
def slot = upsert(ContentSlotModel, 'ContentSlot', 'BodyContentSlot-casidirectMyWalletPage') { sl ->
  sl.name = title + ' (BodyContent)'; sl.active = true; sl.cmsComponents = [comp]
}
upsert(ContentSlotForPageModel, 'ContentSlotForPage', 'BodyContent-casidirectMyWalletPage') { r -> r.position = 'BodyContent'; r.page = page; r.contentSlot = slot }
out << 'page /my-account/wallet (casidirectMyWalletPage) -> CasiMyWalletComponent'

def accountNode = find('CMSNavigationNode', 'MyAccountNavNode')
if (accountNode) {
  def link = upsert(CMSLinkComponentModel, 'CMSLinkComponent', 'CasiMyWalletLink') { l ->
    l.name = title; l.setLinkName(title, EN); l.url = '/my-account/wallet'
  }
  def node = upsert(CMSNavigationNodeModel, 'CMSNavigationNode', 'CasiMyWalletNavNode') { n ->
    n.setName(title); n.setTitle(title, EN); n.parent = accountNode
  }
  upsert(CMSNavigationEntryModel, 'CMSNavigationEntry', 'CasiMyWalletNavEntry') { e -> e.name = title; e.navigationNode = node; e.item = link }
  modelService.refresh(accountNode)
  def kids = new ArrayList(accountNode.children.findAll { it.uid != node.uid })
  def at = kids.findIndexOf { it.uid == 'CasiMyProductsNavNode' }
  if (at < 0) { at = kids.findIndexOf { it.uid == 'OrderHistoryNavNode' } }
  kids.add(at >= 0 ? at + 1 : kids.size(), node)
  if (accountNode.children != kids) { accountNode.children = kids; modelService.save(accountNode) }
  out << 'My Account menu -> ' + kids*.uid
} else {
  out << 'WARN: no MyAccountNavNode in ' + CONTENT_CATALOG
}

if (!de.hybris.platform.core.Registry.getCoreApplicationContext().containsBean('casiLoyaltyService')) {
  out << 'NOTE: this build has no bean casiLoyaltyService yet: deploy the build with casiserviceocc\'s package clm; the destination and page are ready for it.'
}
println out.join('\n')
