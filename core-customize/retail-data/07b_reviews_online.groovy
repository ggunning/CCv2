// Retail 07b: reviews belong to the Online products (the shop and the search read them there; the catalog sync does
// not copy them). 02 writes them on the Staged products; after the sync (07) this moves them to the Online product
// of the same code (as copies: a review's product is fixed once it is saved). An Online product that has reviews already keeps its own, and the Staged ones are dropped.
// Run with commit ON, after 07. Re-runnable.

def CATALOG = 'retailProductCatalog'
def fs = { String q, Map p = [:] -> flexibleSearchService.search(q, p).result }
def staged = catalogVersionService.getCatalogVersion(CATALOG, 'Staged'), online = catalogVersionService.getCatalogVersion(CATALOG, 'Online')
def onStaged = fs("SELECT {r.pk} FROM {CustomerReview AS r JOIN Product AS p ON {r.product}={p.pk}} WHERE {p.catalogVersion}=?cv", [cv: staged])
def moved = 0, dropped = 0, missing = 0
onStaged.groupBy { it.product.code }.each { code, reviews ->
  def target = fs("SELECT {pk} FROM {Product} WHERE {code}=?c AND {catalogVersion}=?cv", [c: code, cv: online])[0]
  if (!target) { missing++; return }
  if (target.productReviews) { modelService.removeAll(reviews); dropped += reviews.size(); return }
  // a review's product can't be changed once saved: copy it onto the Online product, then remove the Staged one
  def copies = reviews.collect { r ->
    def x = modelService.create('CustomerReview')
    x.product = target; x.user = r.user; x.rating = r.rating; x.headline = r.headline; x.comment = r.comment
    x.alias = r.alias; x.language = r.language; x.approvalStatus = r.approvalStatus; x.blocked = r.blocked
    x
  }
  modelService.saveAll(copies); modelService.removeAll(reviews); moved += reviews.size()
}
def total = fs("SELECT {r.pk} FROM {CustomerReview AS r JOIN Product AS p ON {r.product}={p.pk}} WHERE {p.catalogVersion}=?cv", [cv: online]).size()
println "reviews: ${moved} moved to Online, ${dropped} dropped (Online had its own), ${total} on Online products"
if (missing) println "FAIL ${missing} products with reviews are not in Online: run the sync (07) first"
