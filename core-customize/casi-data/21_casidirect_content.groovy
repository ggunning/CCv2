// CASI Direct (B2C) 21: the CMS bits of CASI Direct's own storefront features (js-storefront/casidirect,
// src/app/casi/direct). Run after the content clone into casidirectContentCatalog (02 with overrides) and 05.
//  1. footer: newsletter sign-up box (CMS flex component CasiNewsletterSignupComponent) in FooterSlot
//  2. content pages /newsletter/confirm and /newsletter/unsubscribe (the links in the confirmation mail), with the
//     CMS flex component CasiNewsletterConfirmComponent in Section2A
//  3. product registration: /my-account/products (AccountPageTemplate, BodyContent: CMS flex component
//     CasiMyProductsComponent) with "My products" in the My Account menu, and /register (the QR code in the box;
//     ContentPage1Template, Section2A: CasiRegisterProductComponent)
// My Account > Customer Service needs nothing: the clone has /my-account/support-tickets with the flex component
// SupportTicketHistoryComponent, which the casidirect storefront shows as the CASI service hub.
// Re-runnable. Run in HAC scripting with commit ON.
import de.hybris.platform.cms2.model.contents.components.CMSFlexComponentModel
import de.hybris.platform.cms2.model.contents.components.CMSLinkComponentModel
import de.hybris.platform.cms2.model.navigation.CMSNavigationEntryModel
import de.hybris.platform.cms2.model.navigation.CMSNavigationNodeModel
import de.hybris.platform.cms2.model.contents.contentslot.ContentSlotModel
import de.hybris.platform.cms2.model.pages.ContentPageModel
import de.hybris.platform.cms2.model.relations.ContentSlotForPageModel

def CONTENT_CATALOG = 'casidirectContentCatalog'
def EN = Locale.ENGLISH
def out = []

def cv = catalogVersionService.getCatalogVersion(CONTENT_CATALOG, 'Online')
def fs = { String q, Map p -> flexibleSearchService.search(q, p).result }
def find = { String type, String uid -> fs("SELECT {pk} FROM {" + type + "} WHERE {uid}=?u AND {catalogVersion}=?cv", [u: uid, cv: cv])[0] }
def upsert = { Class cls, String type, String uid, Closure fill ->
  def item = find(type, uid) ?: modelService.create(cls)
  item.uid = uid; item.catalogVersion = cv
  fill(item); modelService.save(item); item
}

// 1. footer ----------------------------------------------------------------------------------------
def signup = upsert(CMSFlexComponentModel, 'CMSFlexComponent', 'CasiNewsletterSignupComponent') { c ->
  c.name = 'CASI Direct newsletter sign-up'; c.flexType = 'CasiNewsletterSignupComponent'
}
def footer = find('ContentSlot', 'FooterSlot')
if (footer) {
  def comps = footer.cmsComponents.findAll { it.uid != signup.uid }
  // after the footer navigation, before the notice paragraph and the rest
  def at = comps.findIndexOf { it.itemtype == 'FooterNavigationComponent' }
  comps.add(at >= 0 ? at + 1 : 0, signup)
  footer.cmsComponents = comps; modelService.save(footer)
  out << 'FooterSlot -> ' + comps*.uid
} else {
  out << 'WARN: no FooterSlot in ' + CONTENT_CATALOG
}

// 2. newsletter pages ------------------------------------------------------------------------------
def template = find('PageTemplate', 'ContentPage1Template')
if (!template) { println 'STOP: no ContentPage1Template in ' + CONTENT_CATALOG + ': run the content clone first'; return }
def confirm = upsert(CMSFlexComponentModel, 'CMSFlexComponent', 'CasiNewsletterConfirmComponent') { c ->
  c.name = 'CASI Direct newsletter confirmation'; c.flexType = 'CasiNewsletterConfirmComponent'
}
[['casidirectNewsletterConfirmPage', '/newsletter/confirm', 'Newsletter confirmation'],
 ['casidirectNewsletterUnsubscribePage', '/newsletter/unsubscribe', 'Unsubscribe from the newsletter']].each { uid, label, title ->
  def page = upsert(ContentPageModel, 'ContentPage', uid) { p ->
    p.name = title; p.setTitle(title, EN); p.label = label; p.masterTemplate = template
    p.defaultPage = true
    p.approvalStatus = de.hybris.platform.cms2.enums.CmsApprovalStatus.APPROVED
  }
  def slot = upsert(ContentSlotModel, 'ContentSlot', 'Section2ASlot-' + uid) { s ->
    s.name = title + ' (Section2A)'; s.active = true; s.cmsComponents = [confirm]
  }
  upsert(ContentSlotForPageModel, 'ContentSlotForPage', 'Section2A-' + uid) { r ->
    r.position = 'Section2A'; r.page = page; r.contentSlot = slot
  }
  out << 'page ' + label + ' (' + uid + ') -> ' + confirm.uid
}

// 3. product registration ------------------------------------------------------------------------
def accountTemplate = find('PageTemplate', 'AccountPageTemplate')
def flexPage = { String uid, String label, String title, def pageTemplate, String position, String flexType ->
  def comp = upsert(CMSFlexComponentModel, 'CMSFlexComponent', flexType) { c -> c.name = title; c.flexType = flexType }
  def page = upsert(ContentPageModel, 'ContentPage', uid) { p ->
    p.name = title; p.setTitle(title, EN); p.label = label; p.masterTemplate = pageTemplate; p.defaultPage = true
    p.approvalStatus = de.hybris.platform.cms2.enums.CmsApprovalStatus.APPROVED
  }
  def slot = upsert(ContentSlotModel, 'ContentSlot', position + 'Slot-' + uid) { sl ->
    sl.name = title + ' (' + position + ')'; sl.active = true; sl.cmsComponents = [comp]
  }
  upsert(ContentSlotForPageModel, 'ContentSlotForPage', position + '-' + uid) { r -> r.position = position; r.page = page; r.contentSlot = slot }
  out << 'page ' + label + ' (' + uid + ') -> ' + flexType
}
if (accountTemplate) {
  flexPage('casidirectMyProductsPage', '/my-account/products', 'My products', accountTemplate, 'BodyContent', 'CasiMyProductsComponent')
} else {
  out << 'WARN: no AccountPageTemplate in ' + CONTENT_CATALOG
}
flexPage('casidirectRegisterProductPage', '/register', 'Register your kit', template, 'Section2A', 'CasiRegisterProductComponent')

// "My products" in the My Account menu, after Order History
def accountNode = find('CMSNavigationNode', 'MyAccountNavNode')
if (accountNode) {
  def link = upsert(CMSLinkComponentModel, 'CMSLinkComponent', 'CasiMyProductsLink') { l ->
    l.name = 'My products'; l.setLinkName('My products', EN); l.url = '/my-account/products'
  }
  def node = upsert(CMSNavigationNodeModel, 'CMSNavigationNode', 'CasiMyProductsNavNode') { n ->
    n.setName('My products'); n.setTitle('My products', EN); n.parent = accountNode
  }
  upsert(CMSNavigationEntryModel, 'CMSNavigationEntry', 'CasiMyProductsNavEntry') { e -> e.name = 'My products'; e.navigationNode = node; e.item = link }
  modelService.refresh(accountNode)
  def kids = new ArrayList(accountNode.children.findAll { it.uid != node.uid })
  def at = kids.findIndexOf { it.uid == 'OrderHistoryNavNode' }
  kids.add(at >= 0 ? at + 1 : kids.size(), node)
  if (accountNode.children != kids) { accountNode.children = kids; modelService.save(accountNode) }
  out << 'My Account menu -> ' + kids*.uid
} else {
  out << 'WARN: no MyAccountNavNode in ' + CONTENT_CATALOG
}

println out.join('\n')
