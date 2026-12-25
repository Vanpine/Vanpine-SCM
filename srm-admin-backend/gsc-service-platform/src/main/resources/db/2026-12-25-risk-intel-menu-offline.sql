-- ============================================================================
-- 2026-12-25 地缘风险工作台（指挥中心）—— 菜单与权限下线
--
-- 背景：地缘风险已并入工作台（Dashboard），不再有独立的「地缘风险」菜单。
--       菜单、权限点及其角色关联行需要一并清理，否则左侧导航仍会显示入口，
--       点进去会落空（前端路由已删除 → 404）。
--
-- 执行顺序：先 SELECT 确认 → 再 DELETE 关联行 → 最后 UPDATE 主表。
--          关联表无 is_deleted 列，只能物理删除；主表走逻辑删除（与项目规范一致）。
-- ============================================================================

-- ① 确认要清理的对象（先跑这三条看结果，确认无误再往下执行）
SELECT id, menu_name, menu_path, perm_code, is_visible, is_deleted
FROM menu
WHERE menu_path = '/admin/risk-intel';

SELECT id, perm_code, perm_name, is_deleted
FROM permission
WHERE perm_code = 'risk-intel';

SELECT COUNT(*) AS role_menu_rows
FROM role_menu
WHERE menu_id IN (SELECT id FROM menu WHERE menu_path = '/admin/risk-intel');

-- ② 清理角色关联行（纯关联表，无 is_deleted，必须物理删除）
DELETE FROM role_menu
WHERE menu_id IN (SELECT id FROM menu WHERE menu_path = '/admin/risk-intel');

DELETE FROM role_permission
WHERE perm_id IN (SELECT id FROM permission WHERE perm_code = 'risk-intel');

-- ③ 主表逻辑删除（保留行，回退时把 is_deleted 改回 0 即可）
UPDATE menu SET is_deleted = 1
WHERE menu_path = '/admin/risk-intel' AND is_deleted = 0;

UPDATE permission SET is_deleted = 1
WHERE perm_code = 'risk-intel' AND is_deleted = 0;

-- ④ 验证：执行后应查不到未删除的菜单行
-- SELECT id, menu_path, is_deleted FROM menu WHERE menu_path = '/admin/risk-intel';
-- 前台表现：重新登录/刷新菜单后，「地缘风险」从左侧导航消失，工作台底部出现地缘风险面板。
