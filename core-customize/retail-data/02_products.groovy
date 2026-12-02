// Retail 02: the Retail sample products, copied from the electronics and powertools sample catalogs into
// retailProductCatalog:Staged, with everything a big-retailer shop shows:
//   pictures      every gallery picture and format, copied as Media of the Retail catalog (bytes copied, so the
//                 Retail catalog does not depend on the sample catalogs once copied)
//   texts         name, summary, description in English and German; brand (manufacturer)
//   specs         the sample classification features (electronics specs), plus Retail's own wasPrice and badge
//   categories    one Retail department leaf (01) and the brand category under "brands" (made here per brand)
//   prices        EUR, gross: the sample USD price (net ones plus 19 % VAT) x 0.93, ending in .99
//   was price     about a third of the products, and the 12 dearest (the Deals shelf): 15-35 % above the price
//   stock         online warehouse 0-300 (about 1 in 20 sold out, for stock alerts), every store 0-12
//   reviews       the sample reviews (electronics), made-up ones for the tools (sample reviewer accounts)
//   references    the sample ones between copied products, SIMILAR and ACCESSORIES for the tools
// Deterministic: the same products, prices and stock on every environment and every run.
//
// Run repeatedly (commit ON) until it prints "DONE": each run copies up to BATCH products that are not complete
// yet; the run that finds none left makes the references and prints DONE. Re-runnable: complete products are
// skipped, and FORCE = true copies them again (pictures, features, prices, stock and reviews are replaced).
// LandscapeCommander `python main.py retail run --env d1` repeats it for you.

def BATCH = 25
def FORCE = false
def TARGET_CATALOG = 'retailProductCatalog'
def LANGS = ['en', 'de']
def EUR_PER_USD = 0.93
def VAT = 1.19

// Retail leaf category -> [sample catalog, sample category codes, how many, order]
// order: 'reviews' = most reviewed first, 'tools' = the dearest 12 then the cheapest (drill bits)
def E = 'electronicsProductCatalog', P = 'powertoolsProductCatalog'
def PICK = [
  'r-dslr':          [E, ['578'], 44, 'reviews'],
  'r-compact':       [E, ['576'], 38, 'reviews'],
  'r-film-cameras':  [E, ['574'], 2, 'reviews'],
  'r-camcorders':    [E, ['584'], 6, 'reviews'],
  'r-webcams':       [E, ['577'], 4, 'reviews'],
  'r-binoculars':    [E, ['1421'], 2, 'reviews'],
  'r-flashes':       [E, ['586'], 4, 'reviews'],
  'r-films':         [E, ['597', '598', '1201'], 9, 'reviews'],
  'r-tapes':         [E, ['604'], 5, 'reviews'],
  'r-cables':        [E, ['934'], 4, 'reviews'],
  'r-batteries':     [E, ['814'], 11, 'reviews'],
  'r-chargers':      [E, ['829'], 9, 'reviews'],
  'r-adapters':      [E, ['827'], 8, 'reviews'],
  'r-flash-memory':  [E, ['902'], 16, 'reviews'],
  'r-drills':        [P, ['1360'], 22, 'tools'],
  'r-grinders':      [P, ['1595'], 10, 'tools'],
  'r-sanders':       [P, ['1596'], 8, 'tools'],
  'r-saws':          [P, ['1631', '1710'], 7, 'tools'],
  'r-rotary':        [P, ['1711'], 4, 'tools'],
  'r-hand-saws':     [P, ['1354'], 2, 'tools'],
  'r-screwdrivers':  [P, ['1593', '1641'], 12, 'tools'],
  'r-hammers':       [P, ['1356', '1597'], 6, 'tools'],
  'r-measuring':     [P, ['1358'], 6, 'tools'],
  'r-cutting':       [P, ['1598', '1731', '1359'], 5, 'tools'],
]
def STORE_WAREHOUSES = ['retail_berlin', 'retail_hamburg', 'retail_munich', 'retail_cologne', 'retail_frankfurt',
                        'retail_stuttgart', 'retail_duesseldorf', 'retail_leipzig', 'retail_walldorf']
def TOOL_REVIEWS = [
  [5, 'Does exactly what it should', 'Solid build, good grip and plenty of power for weekend jobs. Would buy again.'],
  [4, 'Good value', 'Works well for the price. The case could be sturdier, but the tool itself is great.'],
  [5, 'Professional quality', 'I use it every day on site and it has not let me down once.'],
  [3, 'OK for occasional use', 'Fine for small jobs around the house; a bit loud and heavier than I expected.'],
  [4, 'Collected in store the same day', 'Ordered at lunchtime, picked it up on the way home. Does the job nicely.'],
  [5, 'Better than my old one', 'Much lighter and easier to handle than my previous model. Battery lasts all day.'],
  [2, 'Not for heavy work', 'Struggled with hardwood. For softer materials it is fine.'],
  [4, 'Precise and comfortable', 'Feels well balanced in the hand and the results are clean and accurate.'],
]

def fs = { String q, Map p = [:] -> flexibleSearchService.search(q, p).result }
def ctx = de.hybris.platform.core.Registry.getCoreApplicationContext()
def tcv = catalogVersionService.getCatalogVersion(TARGET_CATALOG, 'Staged')
def locales = LANGS.collect { commonI18NService.getLocaleForLanguage(commonI18NService.getLanguage(it)) }
def eur = commonI18NService.getCurrency('EUR')
def pieces = fs("SELECT {pk} FROM {Unit} WHERE {code}='pieces'")[0]
def cat = { String code -> try { categoryService.getCategoryForCode(tcv, code) } catch (e) { null } }
if (!cat('r-dslr') || !cat('brands')) { println 'STOP run 01_catalog.impex first'; return }
def pricingClass = fs("SELECT {c.pk} FROM {ClassificationClass AS c JOIN ClassificationSystemVersion AS v ON {c.catalogVersion}={v.pk} JOIN ClassificationSystem AS s ON {v.catalog}={s.pk}} WHERE {c.code}='retailPricing' AND {s.id}='RetailClassification'")[0]
if (!pricingClass) { println 'STOP class retailPricing missing: run 01_catalog.impex first'; return }
def assignment = { String attr -> pricingClass.declaredClassificationAttributeAssignments.find { it.classificationAttribute.code == attr } }
def qualifierOf = { a -> a.systemVersion.catalog.id + '/' + a.systemVersion.version + '/' + a.classificationClass.code + '.' + a.classificationAttribute.code.toLowerCase() }

// stable pseudo-random number 0..99 per product (same on every environment)
def h = { String code, int salt = 0 -> Math.abs((code + '#' + salt).hashCode() % 100) }
def usd = { p ->
  def rows = p.europe1Prices.findAll { it.currency.isocode == 'USD' && it.price != null }
  if (!rows) return null
  def r = rows.min { it.price }
  r.net ? r.price * VAT : r.price
}
def retailPrice = { double u -> Math.max(1.99, Math.floor(u * EUR_PER_USD) + 0.99) }

// ---- the selection (same order every run) ------------------------------------------------------------
def selection = []   // [sample product, retail leaf code]
def taken = [] as Set
PICK.each { leaf, spec ->
  def scv = catalogVersionService.getCatalogVersion(spec[0], 'Online')
  def pool = spec[1].collectMany { c ->
    def k = categoryService.getCategoryForCode(scv, c)
    ([k] + k.allSubcategories).collectMany { it.products as List }
  }.unique().findAll { it.itemtype == 'Product' && !it.variants && it.picture != null && usd(it) != null && !taken.contains(it.code) }
  def ordered
  if (spec[3] == 'tools') {
    def byPrice = pool.sort(false) { a, b -> usd(b) <=> usd(a) ?: a.code <=> b.code }
    def dear = byPrice.take(Math.min(12, spec[2]))
    ordered = dear + byPrice.reverse().findAll { !dear.contains(it) }
  } else {
    ordered = pool.sort(false) { a, b -> b.productReviews.size() <=> a.productReviews.size() ?: a.code <=> b.code }
  }
  ordered.take(spec[2]).each { p -> taken << p.code; selection << [p, leaf] }
}
// the 12 dearest always have a was price: they fill the Deals shelves of the home and /deals pages
def dearest = selection.sort(false) { a, b -> usd(b[0]) <=> usd(a[0]) }.take(12).collect { it[0].code } as Set

def existing = { String code -> fs("SELECT {pk} FROM {Product} WHERE {code}=?c AND {catalogVersion}=?cv", [c: code, cv: tcv])[0] }
def complete = { t -> t != null && t.picture != null && t.galleryImages && fs("SELECT {pk} FROM {PriceRow} WHERE {product}=?p", [p: t]) }
def todo = selection.findAll { FORCE || !complete(existing(it[0].code)) }

// ---- copy helpers ---------------------------------------------------------------------------------------
def copyMedia = { m ->
  if (m == null) return null
  def t = fs("SELECT {pk} FROM {Media} WHERE {code}=?c AND {catalogVersion}=?cv", [c: m.code, cv: tcv])[0]
  if (!t) {
    t = modelService.create('Media')
    t.code = m.code; t.catalogVersion = tcv
  }
  t.mediaFormat = m.mediaFormat; t.mime = m.mime; t.realFileName = m.realFileName; t.altText = m.altText
  if (m.folder) t.folder = m.folder
  modelService.save(t)
  if (FORCE || !mediaService.hasData(t)) {
    def stream = mediaService.getStreamFromMedia(m)
    try { mediaService.setStreamForMedia(t, stream) } finally { stream.close() }
  }
  t
}
def brandCategory = { p ->
  def b = p.supercategories.find { it.itemtype == 'Category' && it.code.startsWith('brand_') }
  if (!b) return null
  def t = cat(b.code)
  if (!t) {
    t = modelService.create('Category')
    t.code = b.code; t.catalogVersion = tcv
    locales.each { l -> t.setName(b.getName(l) ?: b.getName(Locale.ENGLISH), l) }
    t.supercategories = [cat('brands')]
    modelService.save(t)
  }
  t
}
// authors for the tools' reviews: the sample reviewers (accounts like reviewer10@hybris.com)
def reviewers = fs("SELECT {pk} FROM {Customer} WHERE {uid} LIKE 'reviewer%@hybris.com' ORDER BY {uid}").take(40)
def en = commonI18NService.getLanguage('en')
def approved = de.hybris.platform.customerreview.enums.CustomerReviewApprovalType.APPROVED

def copied = 0
todo.take(BATCH).each { pair ->
  def sp = pair[0], leaf = pair[1], code = sp.code
  def t = existing(code)
  if (!t) { t = modelService.create('Product'); t.code = code; t.catalogVersion = tcv }
  locales.each { l ->
    t.setName(sp.getName(l) ?: sp.getName(Locale.ENGLISH), l)
    t.setSummary(sp.getSummary(l) ?: sp.getSummary(Locale.ENGLISH), l)
    t.setDescription(sp.getDescription(l) ?: sp.getDescription(Locale.ENGLISH), l)
  }
  t.manufacturerName = sp.manufacturerName; t.manufacturerAID = sp.manufacturerAID; t.ean = sp.ean
  t.unit = sp.unit ?: pieces
  t.approvalStatus = de.hybris.platform.catalog.enums.ArticleApprovalStatus.APPROVED
  def classes = sp.supercategories.findAll { it.itemtype == 'ClassificationClass' }
  t.supercategories = ([cat(leaf), brandCategory(sp)] + classes + [pricingClass]).findAll { it }
  modelService.save(t)

  // pictures: the gallery containers with every format, then picture/thumbnail/normal/others/detail
  def byCode = [:]
  def containers = sp.galleryImages.collect { c ->
    def tc = fs("SELECT {pk} FROM {MediaContainer} WHERE {qualifier}=?q AND {catalogVersion}=?cv", [q: c.qualifier, cv: tcv])[0]
    if (!tc) { tc = modelService.create('MediaContainer'); tc.qualifier = c.qualifier; tc.catalogVersion = tcv; modelService.save(tc) }
    def ms = c.medias.collect { m -> def x = copyMedia(m); byCode[m.code] = x; x }
    ms.each { it.mediaContainer = tc }
    modelService.saveAll(ms)
    tc
  }
  def same = { m -> m == null ? null : (byCode[m.code] ?: (byCode[m.code] = copyMedia(m))) }
  t.galleryImages = containers
  t.picture = same(sp.picture); t.thumbnail = same(sp.thumbnail); t.normal = (sp.normal ?: []).collect { same(it) }
  t.others = (sp.others ?: []).collect { same(it) }; t.detail = (sp.detail ?: []).collect { same(it) }
  t.logo = (sp.logo ?: []).collect { same(it) }
  modelService.save(t)

  // features: the sample specs, then was price and badge
  modelService.removeAll(fs("SELECT {pk} FROM {ProductFeature} WHERE {product}=?p", [p: t]))
  def feats = sp.features.collect { f ->
    def n = modelService.create('ProductFeature')
    n.product = t; n.qualifier = f.qualifier; n.classificationAttributeAssignment = f.classificationAttributeAssignment
    n.value = f.value; n.unit = f.unit; n.valuePosition = f.valuePosition; n.featurePosition = f.featurePosition
    n.language = f.language
    n
  }
  def u = usd(sp)
  double price = retailPrice(u)
  def n = h(code)
  def onDeal = dearest.contains(code) || n < 32
  if (onDeal) {
    double was = Math.floor(price * (1.15 + (h(code, 1) % 5) * 0.05)) + 0.99
    if (was > price) {
      def w = modelService.create('ProductFeature')
      def a = assignment('wasPrice')
      w.product = t; w.classificationAttributeAssignment = a; w.qualifier = qualifierOf(a)
      w.value = new BigDecimal(was).setScale(2, BigDecimal.ROUND_HALF_UP); w.valuePosition = 0; w.featurePosition = 0
      feats << w
    }
  }
  def badge = onDeal ? null : (sp.productReviews.size() >= 8 ? 'Bestseller' : (n % 7 == 0 ? 'New' : (n % 11 == 0 ? 'Online only' : null)))
  if (badge) {
    def b = modelService.create('ProductFeature')
    def a = assignment('badge')
    b.product = t; b.classificationAttributeAssignment = a; b.qualifier = qualifierOf(a)
    b.value = badge; b.valuePosition = 0; b.featurePosition = 1
    feats << b
  }
  modelService.saveAll(feats)

  // price (gross EUR). Only the rows bound to THIS product: t.europe1Prices also returns code-based rows
  // (PriceRow.productId, as the electronics sample prices are), which belong to the sample products.
  modelService.removeAll(fs("SELECT {pk} FROM {PriceRow} WHERE {product}=?p", [p: t]))
  def row = modelService.create('PriceRow')
  row.product = t; row.catalogVersion = tcv; row.currency = eur; row.price = price; row.net = false
  row.unit = t.unit; row.minqtd = 1L
  modelService.save(row)

  // stock: online warehouse and every store (StockLevel is per product code and warehouse)
  def stock = { String wh, int qty ->
    def w = fs("SELECT {pk} FROM {Warehouse} WHERE {code}=?c", [c: wh])[0]
    if (!w) return
    def s = fs("SELECT {pk} FROM {StockLevel} WHERE {productCode}=?c AND {warehouse}=?w", [c: code, w: w])[0] ?: modelService.create('StockLevel')
    s.productCode = code; s.warehouse = w; s.available = qty; s.reserved = 0; s.overSelling = 0; s.maxPreOrder = 0; s.preOrder = 0
    s.inStockStatus = de.hybris.platform.basecommerce.enums.InStockStatus.NOTSPECIFIED
    modelService.save(s)
  }
  stock('retail_online', n % 19 == 3 ? 0 : 5 + n * 3)
  STORE_WAREHOUSES.eachWithIndex { wh, i -> stock(wh, (h(code, 10 + i)) % 13) }

  // reviews
  modelService.removeAll(t.productReviews as List)
  def reviews = sp.productReviews.findAll { it.approvalStatus == approved && !it.blocked }.sort(false) { it.pk.longValue }.take(20).collect { r ->
    def x = modelService.create('CustomerReview')
    x.product = t; x.user = r.user; x.rating = r.rating; x.headline = r.headline; x.comment = r.comment; x.alias = r.alias
    x.language = r.language ?: en; x.approvalStatus = approved; x.blocked = false
    x
  }
  if (!reviews && reviewers) {
    (0..<(h(code, 2) % 6)).each { i ->
      def tr = TOOL_REVIEWS[(h(code, 3 + i)) % TOOL_REVIEWS.size()]
      def x = modelService.create('CustomerReview')
      x.product = t; x.user = reviewers[(h(code, 20 + i)) % reviewers.size()]; x.rating = (double) tr[0]
      x.headline = tr[1]; x.comment = tr[2]; x.language = en; x.approvalStatus = approved; x.blocked = false
      reviews << x
    }
  }
  modelService.saveAll(reviews)
  copied++
}

def left = todo.size() - copied
if (left > 0) {
  println "copied ${copied}, MORE ${left} of ${selection.size()} to copy: run again"
  return
}

// ---- all products are there: references -------------------------------------------------------------------
def inRetail = selection.collectEntries { [(it[0].code): existing(it[0].code)] }
def refType = { String c -> de.hybris.platform.catalog.enums.ProductReferenceTypeEnum.valueOf(c) }
def made = 0
def link = { t, target, String type ->
  if (!t || !target || t == target) return
  def have = t.productReferences.find { it.target == target && it.referenceType?.code == type }
  if (have) return
  def r = modelService.create('ProductReference')
  r.source = t; r.target = target; r.referenceType = refType(type); r.active = true; r.preselected = false
  modelService.save(r); made++
}
selection.each { pair ->
  def sp = pair[0], t = inRetail[sp.code]
  sp.productReferences.findAll { it.active != false }.each { r -> link(t, inRetail[r.target?.code], r.referenceType?.code ?: 'SIMILAR') }
}
// tools (no sample references): SIMILAR = the next four in the same leaf; ACCESSORIES = from the hand tools
def byLeaf = selection.groupBy { it[1] }.collectEntries { k, v -> [(k): v.collect { inRetail[it[0].code] }] }
def handTools = ['r-screwdrivers', 'r-measuring', 'r-hammers', 'r-cutting'].collectMany { byLeaf[it] ?: [] }
['r-drills', 'r-grinders', 'r-sanders', 'r-saws', 'r-rotary', 'r-hand-saws', 'r-screwdrivers', 'r-hammers', 'r-measuring', 'r-cutting'].each { leaf ->
  def items = byLeaf[leaf] ?: []
  items.eachWithIndex { t, i ->
    (1..4).each { k -> if (items.size() > 1) link(t, items[(i + k) % items.size()], 'SIMILAR') }
    if (handTools && !handTools.contains(t)) (0..1).each { k -> link(t, handTools[(h(t.code, 30 + k)) % handTools.size()], 'ACCESSORIES') }
  }
}
// cameras without accessories get a memory card and a battery
def cards = byLeaf['r-flash-memory'] ?: [], batteries = byLeaf['r-batteries'] ?: []
((byLeaf['r-dslr'] ?: []) + (byLeaf['r-compact'] ?: []) + (byLeaf['r-camcorders'] ?: [])).each { t ->
  if (!t.productReferences.any { it.referenceType?.code == 'ACCESSORIES' }) {
    if (cards) link(t, cards[h(t.code, 40) % cards.size()], 'ACCESSORIES')
    if (batteries) link(t, batteries[h(t.code, 41) % batteries.size()], 'ACCESSORIES')
  }
}
// every product: SIMILAR = the next four in its leaf (where it has none yet), CROSSELLING = three from a related
// department (the product page's "Similar products" and "You may also like" shelves; the samples have no CROSSELLING)
def related = ['r-dslr': ['r-flashes', 'r-cables', 'r-camcorders'], 'r-compact': ['r-flash-memory', 'r-batteries', 'r-flashes'],
               'r-film-cameras': ['r-films', 'r-flashes'], 'r-camcorders': ['r-tapes', 'r-flash-memory', 'r-webcams'],
               'r-webcams': ['r-cables', 'r-compact'], 'r-binoculars': ['r-compact', 'r-camcorders'],
               'r-flashes': ['r-dslr', 'r-batteries'], 'r-films': ['r-film-cameras', 'r-compact'], 'r-tapes': ['r-camcorders'],
               'r-cables': ['r-dslr', 'r-webcams'], 'r-batteries': ['r-chargers', 'r-compact'], 'r-chargers': ['r-batteries', 'r-adapters'],
               'r-adapters': ['r-batteries', 'r-camcorders'], 'r-flash-memory': ['r-compact', 'r-camcorders'],
               'r-drills': ['r-screwdrivers', 'r-measuring', 'r-rotary'], 'r-grinders': ['r-sanders', 'r-cutting'],
               'r-sanders': ['r-grinders', 'r-measuring'], 'r-saws': ['r-hand-saws', 'r-measuring'], 'r-rotary': ['r-drills', 'r-hammers'],
               'r-hand-saws': ['r-saws', 'r-measuring'], 'r-screwdrivers': ['r-drills', 'r-cutting'], 'r-hammers': ['r-rotary', 'r-measuring'],
               'r-measuring': ['r-saws', 'r-drills'], 'r-cutting': ['r-screwdrivers', 'r-hammers']]
byLeaf.each { leaf, items ->
  def pool = (related[leaf] ?: []).collectMany { byLeaf[it] ?: [] }
  items.eachWithIndex { t, i ->
    modelService.refresh(t)   // the references made above in this run
    if (items.size() > 1 && !t.productReferences.any { it.referenceType?.code == 'SIMILAR' })
      (1..Math.min(4, items.size() - 1)).each { k -> link(t, items[(i + k) % items.size()], 'SIMILAR') }
    if (pool) (0..2).each { k -> link(t, pool[(h(t.code, 50 + k)) % pool.size()], 'CROSSELLING') }
  }
}
def brands = cat('brands').categories.size()
println "DONE ${selection.size()} products in ${PICK.size()} departments' leaves, ${brands} brands, ${made} new references"
