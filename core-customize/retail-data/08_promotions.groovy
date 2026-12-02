// Retail 08: promotions of the Retail site (promotion group retailPromoGrp, made by step sitesetup), customer
// coupons to claim and a timed-access flash sale, compiled and published into promotions-module.
//
//   retail_power_tools_15        15 % off everything in Power tools (a department)
//   retail_memory_3_for_2        Memory cards: buy 3, the cheapest is free (buy X get Y)
//   retail_order_10_over_250     10 EUR off orders over 250 EUR
//   retail_free_delivery_hint    "Spend X more for free delivery" under 50 EUR (the free delivery itself is the
//                                threshold of delivery mode retail-standard, 03_store.impex)
//   retail_flash_sale            timed access (flash buy): FLASH_PERCENT % off one camera for FLASH_DAYS days from the
//                                first run (the rule's dates), at most 2 per order, FLASH_UNITS units (FlashBuyCoupon)
//   customer coupons (claim them at /my-account/coupon/claim/<code>, see them under My coupons):
//     RETAIL-WELCOME10   10 % off the order          RETAIL-5OFF50   5 EUR off orders over 50 EUR
//     RETAIL-CAMERA25    25 EUR off a camera over 300 EUR
//
// Rounds (ROUND = 0, 1, 2...; LandscapeCommander runs them until DONE): round 0 saves coupons and rules; round 1
// creates a compile-and-publish cron job for the Retail rules that are not published yet (as Backoffice's Publish),
// round 2 starts it in the background, later rounds wait for it. (The compiler's threads do not see rules saved in
// the same uncommitted HAC run, and a blocking publish outlasts the HAC proxy.)
// Re-runnable: a published rule that matches this script is left alone; a changed one is updated (its status turns
// MODIFIED) and published again with the new ones. The flash sale keeps its dates once it has started;
// FLASH_RESTART = true starts it again from today.

def ROUND = 0
def GROUP = 'retailPromoGrp'
def CATALOG = 'retailProductCatalog'
def MODULE = 'promotions-module'
def FLASH_PRODUCT = '478828'       // Sony 10.2 MP D-SLR with standard zoom (in stock online; electronics sample code)
def FLASH_PERCENT = 30
def FLASH_DAYS = 30
def FLASH_UNITS = 50
def FLASH_RESTART = false

import groovy.json.JsonOutput
def fs = { String q, Map p = [:] -> flexibleSearchService.search(q, p).result }
// a changed published rule gets a new version (same code, version + 1): always work on the newest
def latestRule = { String code -> fs("SELECT {pk} FROM {PromotionSourceRule} WHERE {code}=?c ORDER BY {version} DESC", [c: code])[0] }
def ctx = de.hybris.platform.core.Registry.getApplicationContext()
def group = fs("SELECT {pk} FROM {PromotionGroup} WHERE {Identifier}=?i", [i: GROUP])[0]
if (!group) { println "STOP promotion group ${GROUP} missing: run step sitesetup first"; return }
def ruleGroup = { String code -> fs("SELECT {pk} FROM {RuleGroup} WHERE {code}=?c", [c: code])[0] }

// parameters with stable uuids, so the messages can name them
def uid = { String rule, String name -> UUID.nameUUIDFromBytes((rule + '/' + name).getBytes('UTF-8')).toString() }
def p = { String rule, String name, String type, value -> [(name): [uuid: uid(rule, name), type: type, value: value]] }
def AMOUNT = 'Enum(de.hybris.platform.ruledefinitions.AmountOperator)'
def COLLECTION = 'Enum(de.hybris.platform.ruledefinitions.CollectionOperator)'
def MONEY = 'Map(ItemType(Currency),java.math.BigDecimal)'
def cats = { String rule, List codes, int qty -> [definitionId: 'y_qualifying_categories', children: [], parameters:
    p(rule, 'operator', AMOUNT, 'GREATER_THAN_OR_EQUAL') + p(rule, 'quantity', 'java.lang.Integer', qty) +
    p(rule, 'categories_operator', COLLECTION, 'CONTAINS_ANY') + p(rule, 'categories', 'List(ItemType(Category))', codes) +
    p(rule, 'catalog', 'ItemType(Catalog)', CATALOG)] }
def total = { String rule, String op, BigDecimal eur -> [definitionId: 'y_cart_total', children: [], parameters:
    p(rule, 'operator', AMOUNT, op) + p(rule, 'value', MONEY, [EUR: eur])] }
def coupons = { String rule, List ids -> [definitionId: 'y_qualifying_coupons', children: [], parameters:
    p(rule, 'coupons', 'List(ItemType(AbstractCoupon))', ids)] }
def products = { String rule, List codes -> [definitionId: 'y_qualifying_products', children: [], parameters:
    p(rule, 'operator', AMOUNT, 'GREATER_THAN_OR_EQUAL') + p(rule, 'quantity', 'java.lang.Integer', 1) +
    p(rule, 'products_operator', COLLECTION, 'CONTAINS_ANY') + p(rule, 'products', 'List(ItemType(Product))', codes) +
    p(rule, 'catalog', 'ItemType(Catalog)', CATALOG)] }
def entryPercent = { String rule, n -> [definitionId: 'y_order_entry_percentage_discount', parameters: p(rule, 'value', 'java.math.BigDecimal', n)] }
def orderPercent = { String rule, n -> [definitionId: 'y_order_percentage_discount', parameters: p(rule, 'value', 'java.math.BigDecimal', n)] }
def orderFixed = { String rule, BigDecimal eur -> [definitionId: 'y_order_fixed_discount', parameters: p(rule, 'value', MONEY, [EUR: eur])] }

// ---- coupons -----------------------------------------------------------------------------------------------
def now = new Date()
def DAY = 86400000L
def yesterday = new Date(now.time - DAY)
def today = { def c = Calendar.instance; c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0); c.time }()
def coupon = { String type, String id, String name, String description, Date start, Date end ->
  def c = fs("SELECT {pk} FROM {AbstractCoupon} WHERE {couponId}=?c", [c: id])[0]
  if (c && c.itemtype != type) { println "FAIL coupon ${id} exists as ${c.itemtype}"; return c }
  if (!c) { c = modelService.create(type); c.couponId = id }
  c.name = name; c.active = true; c.startDate = start; c.endDate = end
  if (type == 'CustomerCoupon') { c.assignable = true; c.description = description }
  modelService.save(c)
  c
}
def farFuture = new java.text.SimpleDateFormat('yyyy-MM-dd').parse('2099-12-31')
coupon('CustomerCoupon', 'RETAIL-WELCOME10', '10% off your order', 'Members welcome offer: 10% off one order.', yesterday, farFuture)
coupon('CustomerCoupon', 'RETAIL-5OFF50', '5 EUR off orders over 50 EUR', 'Take 5 EUR off any order over 50 EUR.', yesterday, farFuture)
coupon('CustomerCoupon', 'RETAIL-CAMERA25', '25 EUR off a camera over 300 EUR', '25 EUR off when your basket has a camera and comes to more than 300 EUR.', yesterday, farFuture)

// the flash sale: a timed-access coupon the shop applies by itself while the sale runs
def flashProduct = fs("SELECT {p.pk} FROM {Product AS p JOIN CatalogVersion AS v ON {p.catalogVersion}={v.pk} JOIN Catalog AS c ON {v.catalog}={c.pk}} WHERE {p.code}=?code AND {c.id}=?cat AND {v.version}='Online'", [code: FLASH_PRODUCT, cat: CATALOG])[0]
def flash = fs("SELECT {pk} FROM {FlashBuyCoupon} WHERE {couponId}='RETAIL-FLASH'")[0]
if (!flashProduct) {
  println "FAIL flash sale: product ${FLASH_PRODUCT} is not in ${CATALOG}:Online (run products and sync first)"
} else {
  def start = (flash && flash.startDate && !FLASH_RESTART) ? flash.startDate : today
  flash = coupon('FlashBuyCoupon', 'RETAIL-FLASH', "Flash sale: ${FLASH_PERCENT}% off " + flashProduct.name, '', start, new Date(start.time + FLASH_DAYS * DAY))
  flash.product = flashProduct; flash.maxProductQuantityPerOrder = 2; flash.originalMaxOrderQuantity = FLASH_UNITS
  modelService.save(flash)
}

// ---- rules -------------------------------------------------------------------------------------------------
def RULES = [
  [code: 'retail_power_tools_15', name: '15% off power tools', group: 'productPromotionRuleGroup', priority: 300,
   conditions: [cats('retail_power_tools_15', ['r-power-tools'], 1)], actions: [entryPercent('retail_power_tools_15', 15)],
   message: '15% off power tools'],
  [code: 'retail_memory_3_for_2', name: 'Memory cards: buy 3, pay for 2', group: 'productPromotionRuleGroup', priority: 290,
   conditions: [[definitionId: 'y_container', parameters: p('retail_memory_3_for_2', 'id', 'java.lang.String', 'CONTAINER_X'),
                 children: [cats('retail_memory_3_for_2x', ['r-memory'], 1)]],
                [definitionId: 'y_container', parameters: p('retail_memory_3_for_2y', 'id', 'java.lang.String', 'CONTAINER_Y'),
                 children: [cats('retail_memory_3_for_2y', ['r-memory'], 1)]]],
   actions: [[definitionId: 'y_partner_order_entry_percentage_discount', parameters:
              p('retail_memory_3_for_2', 'selection_strategy', 'Enum(de.hybris.platform.ruleengineservices.enums.OrderEntrySelectionStrategy)', 'CHEAPEST') +
              p('retail_memory_3_for_2', 'qualifying_containers', 'Map(java.lang.String,java.lang.Integer)', [CONTAINER_X: 2]) +
              p('retail_memory_3_for_2', 'target_containers', 'Map(java.lang.String,java.lang.Integer)', [CONTAINER_Y: 1]) +
              p('retail_memory_3_for_2', 'value', 'java.math.BigDecimal', 100)]],
   message: 'Memory cards 3 for 2: the cheapest one is free'],
  [code: 'retail_order_10_over_250', name: '10 EUR off orders over 250 EUR', group: 'orderPromotionRuleGroup', priority: 200,
   conditions: [total('retail_order_10_over_250', 'GREATER_THAN_OR_EQUAL', 250.0G)], actions: [orderFixed('retail_order_10_over_250', 10.0G)],
   message: 'You saved 10 EUR on your order over 250 EUR'],
  [code: 'retail_free_delivery_hint', name: 'Spend more for free delivery', group: 'orderPromotionRuleGroup', priority: 10,
   conditions: [total('retail_free_delivery_hint', 'LESS_THAN', 50.0G)],
   actions: [[definitionId: 'y_trigger_message_parameterized_cart_total_threshold', parameters:
              p('retail_free_delivery_hint', 'cart_total_threshold_parameter', MONEY, [EUR: 50.0G])]],
   message: 'Spend {' + uid('retail_free_delivery_hint', 'cart_total_threshold_parameter') + '} more for free delivery', potential: true],
  [code: 'retail_coupon_welcome10', name: 'Coupon: 10% off your order', group: 'couponPromotionRuleGroup', priority: 400,
   conditions: [coupons('retail_coupon_welcome10', ['RETAIL-WELCOME10'])], actions: [orderPercent('retail_coupon_welcome10', 10)],
   message: 'Coupon RETAIL-WELCOME10: 10% off your order'],
  [code: 'retail_coupon_5off50', name: 'Coupon: 5 EUR off orders over 50 EUR', group: 'couponPromotionRuleGroup', priority: 390,
   conditions: [coupons('retail_coupon_5off50', ['RETAIL-5OFF50']), total('retail_coupon_5off50', 'GREATER_THAN_OR_EQUAL', 50.0G)],
   actions: [orderFixed('retail_coupon_5off50', 5.0G)], message: 'Coupon RETAIL-5OFF50: 5 EUR off'],
  [code: 'retail_coupon_camera25', name: 'Coupon: 25 EUR off a camera over 300 EUR', group: 'couponPromotionRuleGroup', priority: 380,
   conditions: [coupons('retail_coupon_camera25', ['RETAIL-CAMERA25']), cats('retail_coupon_camera25', ['r-cameras'], 1),
                total('retail_coupon_camera25', 'GREATER_THAN_OR_EQUAL', 300.0G)],
   actions: [orderFixed('retail_coupon_camera25', 25.0G)], message: 'Coupon RETAIL-CAMERA25: 25 EUR off your camera'],
]
if (flash) {
  RULES << [code: 'retail_flash_sale', name: "Flash sale ${FLASH_PERCENT}% off", group: 'productPromotionRuleGroup', priority: 500,
            // as a Backoffice flash buy: the product condition only; the FlashBuyCoupon ties rule, product and limits
            // together (at most 2 per order, checked in the cart), and the rule's own dates make it timed
            conditions: [products('retail_flash_sale', [FLASH_PRODUCT])], start: flash.startDate, end: flash.endDate,
            actions: [entryPercent('retail_flash_sale', FLASH_PERCENT)], message: "Flash sale: ${FLASH_PERCENT}% off, while stocks last"]
}

if (ROUND == 0) {
  RULES.each { d ->
    def r = latestRule(d.code)
    def same = r && r.conditions == JsonOutput.toJson(d.conditions) && r.actions == JsonOutput.toJson(d.actions) &&
               r.messageFired == d.message && r.priority == d.priority && r.name == d.name &&
               r.startDate == d.start && r.endDate == d.end
    if (same && r.status?.code == 'PUBLISHED') { println "rule ${d.code}: published, unchanged"; return }
    if (!r) { r = modelService.create('PromotionSourceRule'); r.code = d.code }
    r.name = d.name; r.description = d.name; r.priority = d.priority; r.maxAllowedRuns = 1; r.stackable = true
    r.ruleGroup = ruleGroup(d.group); r.website = group
    r.conditions = JsonOutput.toJson(d.conditions); r.actions = JsonOutput.toJson(d.actions)
    r.messageFired = d.message; r.startDate = d.start; r.endDate = d.end
    r.excludeFromStorefrontDisplay = false
    // a published rule that changed must be published again (Backoffice marks it MODIFIED the same way)
    if (r.status?.code == 'PUBLISHED') r.status = de.hybris.platform.ruleengineservices.enums.RuleStatus.MODIFIED
    modelService.save(r)
    println "rule ${d.code}: saved (${r.status})"
  }
  if (flash) {
    def fr = latestRule('retail_flash_sale')
    if (fr && flash.rule != fr) { flash.rule = fr; modelService.save(flash) }
    // the flash buy cron job ends the sale at its end date (as Backoffice's flash buy wizard sets it up)
    def flashJobs = fs("SELECT {pk} FROM {CronJob} WHERE {code} LIKE ?c", [c: '%' + flash.couponId + '%'])
    if (!flashJobs) {
      try { ctx.getBean('defaultFlashBuyService').createCronJobForFlashBuyCoupon(flash); println 'flash buy cron job created' }
      catch (e) { println 'flash buy cron job not created: ' + e.message }
    }
  }
  println 'coupons: ' + fs("SELECT {pk} FROM {AbstractCoupon} WHERE {couponId} LIKE 'RETAIL-%'").collect { it.couponId + (it.active ? '' : ' (inactive)') }.join(', ')
  def ymd = new java.text.SimpleDateFormat('yyyy-MM-dd')
  if (flash) println 'flash sale RETAIL-FLASH on ' + FLASH_PRODUCT + ': ' + ymd.format(flash.startDate) + ' to ' + ymd.format(flash.endDate)
  println 'MORE: run again (ROUND = 1) to publish the rules'
  return
}
def mine = { RULES.collect { d -> latestRule(d.code) }.findAll { it } }
def unpublished = { mine().findAll { modelService.refresh(it); it.status?.code != 'PUBLISHED' } }
def jobs = { fs("SELECT {pk} FROM {RuleEngineCronJob} WHERE {code} LIKE 'retail-rules-%' ORDER BY {creationtime} DESC") }
// as Backoffice's Publish: a compile-and-publish cron job, created in one run (committed) and started in the next
if (ROUND == 1) {
  def fresh = unpublished()
  if (!fresh) { println 'all Retail rules are published'; println 'DONE'; return }
  def job = fs("SELECT {pk} FROM {ServicelayerJob} WHERE {code}=?c", [c: 'rules -> Compilation and Publishing for [' + MODULE + ']'])[0] ?:
            fs("SELECT {pk} FROM {ServicelayerJob} WHERE {springId}='ruleEngineCompilePublishJobPerformable'")[0]
  if (!job) { println 'FAIL no compile-and-publish job (ruleEngineCompilePublishJobPerformable)'; return }
  def cj = modelService.create('RuleEngineCronJob')
  cj.code = 'retail-rules-' + System.currentTimeMillis(); cj.job = job
  cj.sourceRules = fresh; cj.srcModuleName = MODULE; cj.targetModuleName = MODULE; cj.enableIncrementalUpdate = false
  modelService.save(cj)
  println "prepared ${cj.code}: " + fresh*.code.join(', ')
  println 'MORE: run again to start it'
  return
}
def cj = jobs()[0]
if (ROUND == 2 && cj && !cj.startTime) {
  cronJobService.performCronJob(cj, false)
  println "started ${cj.code}"
  println 'MORE: publishing in the background'
  return
}
def deadline = System.currentTimeMillis() + 30000
def finished = { modelService.refresh(cj); cj.status?.code in ['FINISHED', 'ABORTED'] }
while (cj && !finished() && System.currentTimeMillis() < deadline) Thread.sleep(3000)
if (cj && !finished() && ROUND < 25) { println "MORE: ${cj.code} ${cj.status}"; return }
def left = unpublished()
println "${cj?.code}: ${cj?.status}/${cj?.result}"
if (left) println 'FAIL not published: ' + left*.code.join(', ') + ' (Backoffice > System > Background processes > ' + cj?.code + ' has the log)'
else println 'published: ' + mine().collect { it.code + ' v' + it.version }.join(', ')
println 'DONE'
