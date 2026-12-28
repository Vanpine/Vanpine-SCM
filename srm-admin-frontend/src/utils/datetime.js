/**
 * 时间格式化工具 — 统一所有后端时间字段的展示格式
 * <p>
 * 后端 LocalDateTime 经 Jackson 默认序列化为 ISO 字符串 "2026-07-23T14:30:45"，
 * 这里直接字符串截取 + 替换 T，得到 "2026-07-23 14:30:45"（24 小时制、带秒）。
 * <p>
 * 关键点：不用 new Date() 解析，避免浏览器按本地时区转换导致显示时间与数据库不一致。
 */

/**
 * 后端时间统一使用的时区偏移
 * <p>
 * 库里存的是东八区墙钟时间（采集侧按系统时区换算，JDBC 也是 serverTimezone=Asia/Shanghai），
 * 而后端序列化 LocalDateTime 时**不带时区**。浏览器 new Date("2026-12-26T19:00:00")
 * 会把这段墙钟当成浏览器本地时间 —— 电脑不在东八区时（或系统时区设错），
 * 算出来的"几分钟前"会整体偏移，严重时全部显示成"刚刚"。
 */
const SERVER_UTC_OFFSET = '+08:00'

/**
 * 把后端返回的时间字符串解析为 Date（无时区时按东八区解释）
 * @param {string} t - 后端时间字符串，如 "2026-12-26T19:00:00"、"2026-12-26T19:00:00Z"
 * @returns {Date|null} 解析失败或空值返回 null
 */
export function parseServerTime(t) {
  if (!t) return null
  const s = String(t).trim().replace(' ', 'T')
  if (!s) return null
  // 已带时区（Z / +08:00 / +0800）说明后端已给出绝对时刻，不再追加
  // 只有日期没有时分秒时补零点，避免拼出非法字符串
  const normalized = /(?:Z|[+-]\d{2}:?\d{2})$/i.test(s)
    ? s
    : `${s.length <= 10 ? `${s}T00:00:00` : s}${SERVER_UTC_OFFSET}`
  const date = new Date(normalized)
  return Number.isNaN(date.getTime()) ? null : date
}

/**
 * 格式化为 "YYYY-MM-DD HH:mm:ss"（24 小时制，带秒，与数据库 DATETIME 完全一致）
 * @param {string} t - 后端返回的 ISO 时间字符串，如 "2026-07-23T14:30:45"
 * @returns {string} "2026-07-23 14:30:45"；空值返回 "无"
 */
export function formatDateTime(t) {
  if (!t) return '无'
  // 取前 19 位 "YYYY-MM-DDTHH:mm:ss"，再把 T 替换为空格
  return String(t).slice(0, 19).replace('T', ' ')
}

/**
 * 格式化为 "YYYY-MM-DD"（仅日期，用于 LocalDate 字段或只需日期的场景）
 * @param {string} t - 后端返回的 ISO 日期/时间字符串
 * @returns {string} "2026-07-23"；空值返回 "无"
 */
export function formatDate(t) {
  if (!t) return '无'
  return String(t).slice(0, 10)
}
