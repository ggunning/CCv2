// Retail 07: publish Staged to Online for the product catalog and the content catalog. Run it with ROUND = 0, 1, 2...
// until it prints DONE (commit ON); LandscapeCommander `python main.py retail run` does that:
//   round 0: makes sure each catalog has a sync job (with the CMS root types for the content catalog) and creates
//            a sync cron job for it. It must be committed before it starts: a sync started in the run that
//            created it is aborted.
//   round 1: starts those cron jobs in the background (a synchronous sync of the pictures outlasts the HAC proxy).
//   then:    waits up to 30 s per run while they run; reports Staged vs Online and prints DONE when they are done.
// Re-runnable (a sync only copies what changed).

def ROUND = 0
def PRODUCT_CATALOG = 'retailProductCatalog'
def CONTENT_CATALOG = 'retail-spaContentCatalog'

def fs = { String q, Map p = [:] -> flexibleSearchService.search(q, p).result }
def setup = de.hybris.platform.core.Registry.getApplicationContext().getBean('setupSyncJobService')
def count = { String type, cv -> fs("SELECT {pk} FROM {" + type + "} WHERE {catalogVersion}=?cv", [cv: cv]).size() }
def targets = [[PRODUCT_CATALOG, 'Product', ['Product']], [CONTENT_CATALOG, 'AbstractPage', ['CMSItem', 'CMSRelation']]]

def mine = fs("SELECT {pk} FROM {CatalogVersionSyncCronJob} WHERE {code} LIKE 'retail-publish-%' ORDER BY {creationtime} DESC")
def latest = targets.collect { t -> mine.find { it.job?.targetVersion?.catalog?.id == t[0] } }.findAll { it }
def running = { cj -> cj.status?.code == 'RUNNING' }
if (ROUND == 0 && latest.any(running)) {
  println 'MORE: a sync of these catalogs is running already; waiting for it instead of starting another'
  return
}
if (ROUND == 0) {
  targets.each { t ->
    def stg = catalogVersionService.getCatalogVersion(t[0], 'Staged'), onl = catalogVersionService.getCatalogVersion(t[0], 'Online')
    if (!stg || !onl || count(t[1], stg) == 0) { println "STOP ${t[0]}: Staged is missing or empty"; return }
    def fit = { fs("SELECT {pk} FROM {CatalogVersionSyncJob} WHERE {sourceVersion}=?s AND {targetVersion}=?t", [s: stg, t: onl])
                  .findAll { it.active }.sort(false) { it.creationtime } }
    if (!fit()) { if (t[1] == 'Product') setup.createProductCatalogSyncJob(t[0]) else setup.createContentCatalogSyncJob(t[0]) }
    def job = fit()[0]
    if (!job) { println "FAIL no sync job for ${t[0]}"; return }
    def missing = t[2].findAll { !job.rootTypes*.code.contains(it) }
    if (missing) { job.rootTypes = (job.rootTypes as List) + missing.collect { typeService.getComposedTypeForCode(it) }; modelService.save(job) }
    def cj = modelService.create('CatalogVersionSyncCronJob')
    cj.job = job; cj.code = 'retail-publish-' + t[0] + '-' + System.currentTimeMillis()
    modelService.save(cj)
    println "prepared ${cj.code} (job ${job.code})"
  }
  println 'MORE: run again (ROUND = 1) to start the sync'
  return
}
if (ROUND == 1) {
  latest.findAll { !it.startTime && it.status?.code != 'RUNNING' }.each { cj -> cronJobService.performCronJob(cj, false); println "started ${cj.code}" }
  println 'MORE: syncing in the background'
  return
}
def deadline = System.currentTimeMillis() + 30000
// a background job takes a moment to start; one that has not started after a few rounds never will (another sync
// of the same catalog was running), and is reported as a failure below
def done = { cj -> modelService.refresh(cj); cj.status?.code in ['FINISHED', 'ABORTED'] || (ROUND > 6 && !cj.startTime && !running(cj)) }
while (!latest.every(done) && System.currentTimeMillis() < deadline) Thread.sleep(3000)
def busy = latest.findAll { !done(it) }
if (busy) { println 'MORE: still syncing ' + busy*.code.join(', '); return }
latest.each { cj ->
  def catalog = cj.job.targetVersion.catalog.id
  def t = targets.find { it[0] == catalog }
  def staged = count(t[1], cj.job.sourceVersion), online = count(t[1], cj.job.targetVersion)
  def secs = cj.startTime && cj.endTime ? ((cj.endTime.time - cj.startTime.time) / 1000) as int : -1
  println "sync ${catalog}: ${cj.status}/${cj.result} in ${secs}s; ${t[1]} Staged ${staged} / Online ${online}"
  if (cj.result?.code != 'SUCCESS' || online < staged) println "FAIL ${catalog}: sync ${cj.result}, Online ${online} of ${staged}"
}
println 'DONE'
