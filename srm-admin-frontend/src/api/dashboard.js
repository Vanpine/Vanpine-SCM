/**
 * SCM Admin - 工作台统计数据 API
 * 后端路径: /api/admin/dashboard
 */
import request from './request'

/**
 * 获取工作台数据（按角色返回 stats/todos/recentActivities，外加全员可见的 riskIntel）
 * GET /api/admin/dashboard
 * @param {string} role - 角色标识（SUPER_ADMIN / TENANT_ADMIN / BUYER / SUPPLIER / BOTH）
 * @param {number} [riskHours] - 地缘风险地图窗口（小时）：24 / 168 / 720
 */
export function fetchDashboardStats(role, riskHours) {
  return request.get('/admin/dashboard', { params: { role, riskHours } })
}
