// CASI Shop — turn the cloned powertools CMS (casiContentCatalog:Online) into the CASI Shop.
//  1. category navigation: Ontologies / Service plans / All products
//  2. homepage: CASI hero paragraph first, stock banners removed from the homepage's own slots
//  3. every product carousel shows the CASI products
//  4. order details page: add the CMS flex component CasiS4ReturnsComponent (returns, casireturnsocc)
// Re-runnable. Run in HAC scripting with commit ON (after 02_content_clone.groovy).
import de.hybris.platform.cms2.model.contents.components.CMSParagraphComponentModel
import de.hybris.platform.cms2.model.contents.components.CMSLinkComponentModel
import de.hybris.platform.cms2.model.navigation.CMSNavigationNodeModel
import de.hybris.platform.cms2.model.navigation.CMSNavigationEntryModel
import de.hybris.platform.cms2.model.contents.components.CMSFlexComponentModel

// CASI Direct runs this on its own clone (of electronics-spa) with its own values.
def CONTENT_CATALOG = 'casiContentCatalog'
def PRODUCT_CATALOG = 'casiProductCatalog'
def SITE = 'casi-spa'
def HERO_TITLE = 'Basic Ontology: one shared language for your business'
// one line each: `casi run` replaces a whole `def NAME = ...` line
def HERO_TEXT = 'Customers, products, orders and returns, modelled once and used everywhere. Ships as a boxed set with a printed reference and USB media; add a service plan for a year of updates and expert support.'
def ADD_RETURNS = true   // CasiS4ReturnsComponent on the order details page (casireturnsocc)
def EXTRA_DROP = []      // more component types to drop from the homepage (CASI Direct: the electronics merchandising carousel)
def NAV = [['Ontologies', 'casi-ontologies'], ['Service plans', 'casi-services'], ['All products', 'casi-all']]   // [title, category code]
def ALL_CATEGORY = 'casi-all'   // the hero's link
def HERO_LINK = 'Shop the Basic Ontology'
def CAROUSEL = ['CASI-ONTOLOGY-ADV', 'CASI-ONTOLOGY', 'CASI-ONTOLOGY-PLAN']   // products in every product carousel
def cv = catalogVersionService.getCatalogVersion(CONTENT_CATALOG, 'Online')
def productCv = catalogVersionService.getCatalogVersion(PRODUCT_CATALOG, 'Online')
def EN = Locale.ENGLISH
def out = []
def find = { String type, String uid -> flexibleSearchService.search("SELECT {pk} FROM {" + type + "} WHERE {uid}=?u AND {catalogVersion}=?cv", [u: uid, cv: cv]).result[0] }
def inCv = { String type -> flexibleSearchService.search("SELECT {pk} FROM {" + type + "} WHERE {catalogVersion}=?cv", [cv: cv]).result }
def upsert = { Class cls, String type, String uid, Closure fill ->
  def item = find(type, uid) ?: modelService.create(cls)
  item.uid = uid; item.catalogVersion = cv
  fill(item); modelService.save(item); item
}

// 1. category navigation --------------------------------------------------------------
def root = upsert(CMSNavigationNodeModel, 'CMSNavigationNode', 'CasiCategoryNavNode') { n -> n.setName('CASI categories'); n.setTitle('CASI categories', EN) }
def navNodes = NAV.collect { title, code ->
  def key = code.replaceFirst(/^[a-z]+-/, '').capitalize()
  def link = upsert(CMSLinkComponentModel, 'CMSLinkComponent', 'Casi' + key + 'Link') { l -> l.name = title; l.setLinkName(title, EN); l.url = '/c/' + code }
  def node = upsert(CMSNavigationNodeModel, 'CMSNavigationNode', 'Casi' + key + 'NavNode') { n -> n.setName(title); n.setTitle(title, EN); n.parent = root }
  upsert(CMSNavigationEntryModel, 'CMSNavigationEntry', 'Casi' + key + 'NavEntry') { e -> e.name = title; e.navigationNode = node; e.item = link }
  node
}
// only these, in this order (a run with other NAV values leaves the old nodes out of the menu)
if (root.children != navNodes) { root.children = navNodes; modelService.save(root) }
inCv('CategoryNavigationComponent').each { c -> c.navigationNode = root; c.name = 'CASI Category Navigation'; modelService.save(c); out << 'category nav -> CasiCategoryNavNode: ' + c.uid }

// 2. homepage hero ----------------------------------------------------------------------
def hero = upsert(CMSParagraphComponentModel, 'CMSParagraphComponent', 'CasiHeroParagraph') { p ->
  p.name = 'CASI hero'
  p.setContent('<div class="casi-hero"><h1>' + HERO_TITLE + '</h1><p>' + HERO_TEXT + '</p>' +
    '<a href="/' + SITE + '/en/EUR/c/' + ALL_CATEGORY + '">' + HERO_LINK + '</a></div>', EN)
}
def homepage = flexibleSearchService.search("SELECT {pk} FROM {ContentPage} WHERE {uid}='homepage' AND {catalogVersion}=?cv", [cv: cv]).result[0]
def bannerTypes = ['SimpleResponsiveBannerComponent', 'BannerComponent', 'SimpleBannerComponent', 'RotatingImagesComponent', 'SimpleResponsiveBannerComponent'] + EXTRA_DROP
def pageSlots = flexibleSearchService.search("SELECT {pk} FROM {ContentSlotForPage} WHERE {page}=?p", [p: homepage]).result.sort(false) { it.position }
pageSlots.each { b ->
  def slot = b.contentSlot
  def kept = slot.cmsComponents.findAll { !(it.itemtype in bannerTypes) && it.uid != 'CasiHeroParagraph' }
  if (b.position == 'Section1') kept = [hero] + kept
  if (kept != slot.cmsComponents) { slot.cmsComponents = kept; modelService.save(slot); out << 'homepage slot ' + b.position + ' -> ' + kept*.uid }
}
if (!pageSlots.any { it.position == 'Section1' }) out << 'WARN: homepage has no Section1 page slot: ' + pageSlots*.position

// 3. product carousels show the CASI products ---------------------------------------------
// The Advanced Ontology (sold as a bundle with a service plan, 16) comes first: it is the shop's best seller.
// Its own plans are not listed: they are not sold on their own. A product that is not there yet (01 not
// re-run) is left out instead of stopping the script.
def casiProducts = CAROUSEL.collect { code ->
  try { productService.getProductForCode(productCv, code) } catch (e) { out << 'WARN: no product ' + code; null }
}.findAll { it }
inCv('ProductCarouselComponent').each { c -> c.products = casiProducts; c.categories = []; modelService.save(c) }
out << 'product carousels -> CASI products: ' + inCv('ProductCarouselComponent').size()

// 4. returns on the order details page ------------------------------------------------------
if (ADD_RETURNS) {
def returnsComp = upsert(CMSFlexComponentModel, 'CMSFlexComponent', 'CasiS4ReturnsComponent') { c -> c.name = 'CASI S/4 returns'; c.flexType = 'CasiS4ReturnsComponent' }
def orderPage = flexibleSearchService.search("SELECT {pk} FROM {ContentPage} WHERE {uid}='order' AND {catalogVersion}=?cv", [cv: cv]).result[0]
def body = flexibleSearchService.search("SELECT {pk} FROM {ContentSlotForPage} WHERE {page}=?p AND {position}='BodyContent'", [p: orderPage]).result[0]?.contentSlot
if (body) {
  def comps = body.cmsComponents.findAll { it.uid != returnsComp.uid }
  def at = comps.findIndexOf { it.uid == 'AccountOrderDetailsPDFInvoicesComponent' }
  comps.add(at >= 0 ? at + 1 : comps.size(), returnsComp)
  body.cmsComponents = comps; modelService.save(body)
  out << 'order page BodyContent -> ' + comps*.uid
} else {
  out << 'WARN: order page BodyContent slot not found'
}
}

println out.join('\n')
