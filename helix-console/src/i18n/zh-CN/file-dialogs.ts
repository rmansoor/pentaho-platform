/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

// Machine translation, 2026-12-22. Not reviewed (CWBA-54).
/** Texts of Files dialogs that load on demand (CWBA-23): not in the first download. */
export const fileDialogs = {
  moveOpens: {
    title: '{count, plural, one {移动后 # 个项目将对更多人可见} other {移动后 # 个项目将对更多人可见}}',
    why: '它们使用所在文件夹的权限，因此在 {folder} 中还可被以下人员看到：{who}。',
    move: '仍然移动',
    copyTitle: '{count, plural, one {副本将对更多人可见} other {# 个副本将对更多人可见}}',
    copyWhy: '副本使用其新文件夹的权限，因此在 {folder} 中还可被以下人员看到：{who}。',
    copy: '仍然复制',
    uncheckedTitle: '无法检查在该位置谁能看到这些内容',
    unchecked: '无法检查在 {folder} 中谁能看到以下内容：{names}。',
  },
  details: {
    label: '详细信息',
    title: '详细信息',
    close: '关闭详细信息面板',
    items: '项目',
    totalSize: '文件总大小：{size}',
    open: '打开',
    properties: '属性…',
  },
};

export const reviewed = false;
