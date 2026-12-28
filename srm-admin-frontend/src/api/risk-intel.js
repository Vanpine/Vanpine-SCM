/**
 * SCM Admin - 地缘风险情报 API
 * 后端路径前缀: /api/admin/risk-intel（baseURL 已含 /api，此处不再重复）
 */
import request from './request'

/**
 * 地缘风险事件分页查询
 * @param {{ page?: number, pageSize?: number, eventType?: string, minSeverity?: number,
 *           keyword?: string, country?: string, sourceCode?: string }} params
 */
export function listRiskIntelEvents(params) {
  return request.get('/admin/risk-intel/events', { params })
}

/**
 * 数据源选项（各情报源及其库内事件数）
 * <p>无数据的源也会返回（eventCount = 0），由页面标注「无数据」，
 * 便于区分「这个源没筛到」和「这个源本身没产出」。
 */
export function listRiskIntelSources() {
  return request.get('/admin/risk-intel/sources')
}

/**
 * 手动触发一轮采集（全部启用源，异步执行，立即返回）
 * <p>单个源的全量名单下载可能耗时数分钟，因此后端立即返回、后台执行；
 * 进度看列表变化或数据源「最近采集」时间。
 */
export function collectRiskIntelEvents() {
  return request.post('/admin/risk-intel/collect')
}

/**
 * 生成指定自然日的地缘风险日报（不传则默认昨天）
 * @param {string} [date] yyyy-MM-dd
 */
export function generateRiskIntelDigest(date) {
  return request.post('/admin/risk-intel/digest/generate', null, {
    params: date ? { date } : {},
  })
}
