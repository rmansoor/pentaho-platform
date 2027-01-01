/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

// Machine translation, 2026-12-22. Not reviewed (CWBA-54).
import type { Catalog } from '..';

/** Words used all over the console. */
export const common: Catalog['common'] = {
  cancel: '取消',
  ok: '确定',
  save: '保存',
  saveChanges: '保存更改',
  saving: '正在保存…',
  delete: '删除',
  remove: '移除',
  edit: '编辑',
  close: '关闭',
  refresh: '刷新',
  retry: '重试',
  signIn: '登录',
  loading: '正在加载…',
  dismiss: '关闭',
  skipToContent: '跳到内容',
  database: '数据库',
  favoriteAdded: '已将“{name}”添加到收藏夹',
  favoriteRemoved: '已将“{name}”从收藏夹中移除',
  optional: '{label}（可选）',
  none: '—',
  /** CWBA-1032: content whose engine plugin isn't installed. */
  engines: {
    names: { reporting: 'Reporting', pipelines: 'Pipelines', analysis: 'Analysis' },
    needs: '此内容需要 {engine} 插件。',
    needsDesigner: '编辑此内容需要 {engine} 设计器插件。',
    askAdmin: '请联系管理员安装。',
    install: '安装',
    tag: '需要 {engine} 插件',
  },
  errors: {
    signedOut: '您已退出登录',
    signedOutHint: '请登录 {product} 服务器，然后重试。',
    unreachable: '无法连接到 {product} 服务器',
    unreachableHint: '请检查服务器是否正在运行，然后重试。',
    unavailable: '此文件夹不可用',
    unavailableHint: '它可能已被移动或删除，或者您没有访问权限。',
    generic: '无法加载此内容',
    serverUnreachable: '无法连接到 {product} 服务器。',
    notSignedIn: '未登录。',
    permissionRequired: '您需要“{permission}”权限。',
    scheduleRefused: '服务器拒绝了此计划（{status}）。',
    blockoutCheck: '服务器无法检查停用时段（{status}）。',
    backgroundFailed: '无法将报表移至后台运行（{status}）。',
    uploadType: '此类文件无法存储在资源库中。',
    uploadDenied: '您没有在此处上传的权限。',
    uploadDamaged: '服务器无法导入该文件。文件可能已损坏，或不是该类型的有效文件。',
    uploadRefusedFile: '{file}：{reason}',
    uploadFailed: '上传失败（{status}）。',
    restoreFailed: '还原失败（{status}）',
    badName: '该名称包含资源库不允许的字符。',
    renameFailed: '无法重命名（服务器错误 {status}）。',
    nameTaken: '此处已存在同名的文件或文件夹。',
    folderFailed: '无法创建文件夹（{status}）。',
    mailNotSaved: '设置未保存（{status}）。',
    mailTestFailed: '无法运行测试（{status}）。',
    connectionNotSaved: '连接未保存（{status}）。',
    nothingChanged: '没有任何更改。',
    nothingRemoved: '没有移除任何内容',
    deleteFailed: '删除失败（{status}）',
  },
};

export const reviewed = false;
