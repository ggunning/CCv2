// Retail 05: search config retailIndex, a copy of the sample electronicsIndex, then (second run) the index.
//
// The Retail products come from the electronics sample (02), and the Retail catalog keeps the codes the
// electronics value providers look for (root category "1" for the category facet, "brands" for the brand facet),
// so the electronics search set-up fits as it is: category and brand facets, price ranges, rating, stock and
// "available in stores" (click & collect), the camera spec facets, six sorts, the free-text template.
// What changes: name/prefix, the catalog (retailProductCatalog:Online), currency EUR, languages en + de.
// Saved as ONE graph (saveAll): the config validator needs the type and its properties at save time.
// Then: store retail -> retailIndex. Indexing runs in worker threads that can't see uncommitted data, so the
// full index is a second run with INDEX = true. Re-runnable: an existing retailIndex is only re-pointed.

def NAME = 'retailIndex'
def FROM = 'electronicsIndex'
def PREFIX = 'retail'
def STORE = 'retail'
def PRODUCT_CATALOG = 'retailProductCatalog'
def CURRENCIES = ['EUR']
def LANGUAGES = ['en', 'de']
def INDEX = false

def fs = { String q, Map p = [:] -> flexibleSearchService.search(q, p).result }
def ctx = de.hybris.platform.core.Registry.getCoreApplicationContext()
def online = catalogVersionService.getCatalogVersion(PRODUCT_CATALOG, 'Online')
def locales = LANGUAGES.collect { commonI18NService.getLocaleForLanguage(commonI18NService.getLanguage(it)) }
def store = baseStoreService.getBaseStoreForUid(STORE)
if (!store) { println "STOP store ${STORE} missing: run 03_store.impex first"; return }

def cfg = fs("SELECT {pk} FROM {SolrFacetSearchConfig} WHERE {name}=?n", [n: NAME])[0]
if (!cfg) {
  def from = fs("SELECT {pk} FROM {SolrFacetSearchConfig} WHERE {name}=?n", [n: FROM])[0]
  if (!from) { println "STOP no ${FROM} on this environment (electronics sample data)"; return }
  def map = [:]          // sample item -> its copy, to re-point references inside the copied graph
  def made = []
  // a new item of the same type with the plain attributes of the old one (localized ones per language);
  // relations are not copied (a one-to-many would MOVE the sample's children), except KEEP
  def dup = { old, Map set, List keep = [] ->
    def t = modelService.create(old.itemtype)
    typeService.getAttributeDescriptorsForType(typeService.getComposedTypeForCode(old.itemtype)).each { ad ->
      def q = ad.qualifier
      if (!ad.declaringEnclosingType.code.startsWith('Solr') || set.containsKey(q)) return
      if (ad instanceof de.hybris.platform.core.model.type.RelationDescriptorModel && !keep.contains(q)) return
      if (!ad.writable && !ad.initial) return
      try {
        if (ad.localized) {
          locales.each { l -> def v = modelService.getAttributeValue(old, q, l); if (v != null) modelService.setAttributeValue(t, q, v, l) }
        } else {
          def v = modelService.getAttributeValue(old, q)
          if (v instanceof Collection) v = v.collect { map[it] ?: it }
          else if (v != null && map[v]) v = map[v]
          if (v != null) modelService.setAttributeValue(t, q, v)
        }
      } catch (e) { /* attribute without a getter on this type */ }
    }
    set.each { k, v -> modelService.setAttributeValue(t, k, v) }
    map[old] = t; made << t
    t
  }
  cfg = dup(from, [name: NAME, indexNamePrefix: PREFIX, description: 'Retail search (copy of ' + FROM + ')',
                   catalogVersions: [online], currencies: CURRENCIES.collect { commonI18NService.getCurrency(it) },
                   languages: LANGUAGES.collect { commonI18NService.getLanguage(it) }], ['solrValueRangeSets'])
  def oldType = from.solrIndexedTypes[0]
  def type = dup(oldType, [identifier: PREFIX + 'ProductType', solrFacetSearchConfig: cfg, indexName: null])
  def props = oldType.solrIndexedProperties.collect { p -> dup(p, [name: p.name, solrIndexedType: type], ['rangeSets']) }
  def sorts = oldType.sorts.collect { s ->
    def n = dup(s, [code: s.code, indexedType: type])
    n.fields = s.fields.collect { f -> dup(f, [fieldName: f.fieldName, ascending: f.ascending, sort: n]) }
    n
  }
  def queries = oldType.solrIndexerQueries.collect { q ->
    def n = dup(q, [identifier: q.identifier.replaceFirst('^[^-]+', PREFIX), solrIndexedType: type, type: q.type])
    n.solrIndexerQueryParameters = q.solrIndexerQueryParameters.collect { p -> dup(p, [solrIndexerQuery: n]) }
    n
  }
  def templates = fs("SELECT {pk} FROM {SolrSearchQueryTemplate} WHERE {indexedType}=?t", [t: oldType]).collect { tpl ->
    def n = dup(tpl, [name: tpl.name, indexedType: type])
    n.searchQueryProperties = tpl.searchQueryProperties.collect { sp -> dup(sp, [indexedProperty: map[sp.indexedProperty], searchQueryTemplate: n]) }
    n.searchQuerySorts = tpl.searchQuerySorts.collect { ss -> dup(ss, [searchQueryTemplate: n]) }
    n
  }
  // the in-memory graph the validators check (the casi-data 04b recipe)
  cfg.solrIndexedTypes = [type]
  type.solrIndexedProperties = props; type.sorts = sorts; type.solrIndexerQueries = queries; type.searchQueryTemplates = templates
  modelService.saveAll(made)
  println "created ${NAME} from ${FROM}: ${props.size()} properties, " + made.count { it.itemtype == 'SolrSort' } + ' sorts, ' + made.size() + ' items'
} else {
  println "${NAME} exists"
  if (cfg.catalogVersions != [online]) { cfg.catalogVersions = [online]; modelService.save(cfg); println "${NAME} now indexes ${PRODUCT_CATALOG}:Online" }
}

// the price facet's ranges are per currency (electronics has USD and JPY ones): Retail sells in EUR
def RANGES = [['0-25 €', 0, 24.99], ['25-50 €', 25, 49.99], ['50-100 €', 50, 99.99], ['100-250 €', 100, 249.99],
              ['250-500 €', 250, 499.99], ['500-1,000 €', 500, 999.99], ['1,000 € and more', 1000, 1000000]]
def rangeSet = fs("SELECT {pk} FROM {SolrValueRangeSet} WHERE {name}='retailPriceRangeEUR'")[0]
if (!rangeSet) {
  rangeSet = modelService.create('SolrValueRangeSet')
  rangeSet.name = 'retailPriceRangeEUR'; rangeSet.qualifier = 'EUR'; rangeSet.type = 'double'
  rangeSet.solrValueRanges = RANGES.collect { r ->
    def v = modelService.create('SolrValueRange')
    v.name = r[0]; v.from = r[1] as String; v.to = r[2] as String; v.solrValueRangeSet = rangeSet
    v
  }
  modelService.saveAll([rangeSet] + rangeSet.solrValueRanges)
}
cfg.solrIndexedTypes*.solrIndexedProperties.flatten().findAll { it.rangeSets }.each { prop ->
  if (!prop.rangeSets.contains(rangeSet) && prop.rangeSets.any { it.qualifier }) {
    prop.rangeSets = prop.rangeSets.findAll { it.qualifier == 'EUR' } + [rangeSet]
    modelService.save(prop)
    println "property ${prop.name}: price ranges " + prop.rangeSets*.name.join(', ')
  }
}

if (store.solrFacetSearchConfiguration != cfg) { store.solrFacetSearchConfiguration = cfg; modelService.save(store) }
println 'store ' + STORE + ' -> ' + store.solrFacetSearchConfiguration.name

if (INDEX) {
  ctx.getBean('defaultFacetSearchConfigCacheService').invalidate(NAME)
  def facetCfg = ctx.getBean('defaultFacetSearchConfigService').getConfiguration(NAME)
  ctx.getBean('defaultIndexerService').performFullIndex(facetCfg)
  println 'full index done'
}
