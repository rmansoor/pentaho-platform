/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

// Machine translation, 2026-12-22. Not reviewed (CWBA-54).
/** The apply-to-children dialog's texts (CWBA-26, PRP-05): loaded with the dialog, not in the first download. */
export const applyChildren = {
  title: '将“{name}”的权限应用到其中的所有内容',
  progress: '进度',
  scanning: '正在读取权限：您可见的 {total} 个项目中已完成 {done} 个…',
  applying: '正在更改权限：{done}/{total}…',
  undoing: '正在恢复权限：{done}/{total}…',
  tooMany: '其中包含 {count} 个项目，超过 2,000 个。请对较小的文件夹执行此操作。',
  nothing: '您可见的 {count} 个项目都没有自己的权限：它们已在使用此文件夹的权限。无需执行任何操作。',
  summary: '在您可见的 {scanned} 个项目中，{count, plural, one {有 # 个项目} other {有 # 个项目}}{count, plural, one {拥有自己的权限，将改为使用此文件夹的权限。} other {拥有自己的权限，将改为使用此文件夹的权限。}}您看不到的项目不包括在内。',
  opens: '{count, plural, one {# 个项目将对更多人可见。} other {# 个项目将对更多人可见。}}这些项目列在最前面。',
  unreadable: '{count, plural, one {# 个项目无法读取，将保持不变。} other {# 个项目无法读取，将保持不变。}}',
  list: '将要更改的项目',
  gains: '获得访问权限：{who}',
  loses: '失去访问权限：{who}',
  same: '相同的人员保留相同的访问权限。',
  confirm: '{count, plural, one {替换 # 个项目的权限} other {替换 # 个项目的权限}}',
  confirmOpens: '{count, plural, one {替换 # 个项目的权限} other {替换 # 个项目的权限}}（{opens} 个将对更多人可见）',
  done: '{count, plural, one {# 个项目现在使用此文件夹的权限。} other {# 个项目现在使用此文件夹的权限。}}',
  undone: '{count, plural, one {# 个项目已恢复自己的权限。} other {# 个项目已恢复自己的权限。}}',
  changedSince: '{count, plural, one {# 个项目在预览后已更改，因此保持不变：} other {# 个项目在预览后已更改，因此保持不变：}}',
  failed: '{count, plural, one {# 个项目无法更改：} other {# 个项目无法更改：}}',
  undo: '撤销',
  leaveTitle: '中途停止？',
  leaveDescription: '权限仍在更改中。现在离开将导致操作中途停止。',
  stay: '留下',
  leave: '仍然离开',
  withFollowers: '加上其中跟随它们的项目，共有 {count} 个项目会更改。',
  followers: '{count, plural, one {以及其中跟随它的 # 个项目} other {以及其中跟随它的 # 个项目}}',
  folderChanged: '此文件夹的权限在预览后已更改，因此未做任何更改。请重新预览，查看现在应用这些权限的效果。',
  previewAgain: '重新预览',
};

export const reviewed = false;
