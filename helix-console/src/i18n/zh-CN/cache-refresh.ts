/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

// Machine translation, 2026-12-22. Not reviewed (CWBA-54).
/** The Simplified Chinese of ../en/cache-refresh.ts. */
export const refresh = {
  title: '刷新缓存',
  intro: '在控制台之外进行更改后（例如在磁盘上编辑了设置文件、数据模型或分析架构），让服务器重新读取其保存在内存中的内容。',
  all: '全部刷新',
  refreshingAll: '正在刷新…',
  button: '刷新',
  refreshing: '正在刷新…',
  one: '刷新 {name}',
  done: '{name} 已刷新',
  allDone: '{count, plural, one {# 个缓存已刷新} other {全部 # 个缓存已刷新}}',
  failed: '无法刷新 {name}：{message}',
  lastRefreshed: '上次刷新：{when}',
  caches: {
    systemSettings: { label: '系统设置', hint: '重新读取 pentaho-solutions/system 中的文件。' },
    metadata: { label: '报表元数据', hint: '重新加载报表和数据源使用的元数据模型。' },
    globalActions: { label: '全局变量', hint: '重新运行全局操作，使会话变量和全局变量保持最新。' },
    mondrianSchemaCache: { label: '分析架构缓存', hint: 'Mondrian：重新加载所有分析架构并清除其缓存结果。' },
    reportingDataCache: { label: '报表数据缓存', hint: '清除报表保存的查询结果，使下次运行时读取数据库。' },
    authorizationDecisionCache: { label: '授权缓存', hint: '清除服务器记住的权限判定，使更改后的角色和权限立即生效。' },
  },
};

export const reviewed = false;
