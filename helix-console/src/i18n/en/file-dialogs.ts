/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/** Texts of Files dialogs that load on demand (CWBA-23): not in the first download. */
export const fileDialogs = {
  moveOpens: {
    title: '{count, plural, one {Moving makes # item visible to more people} other {Moving makes # items visible to more people}}',
    why: 'They use their folder’s permissions, so in {folder} they can also be seen by: {who}.',
    move: 'Move anyway',
    copyTitle: '{count, plural, one {The copy will be visible to more people} other {The # copies will be visible to more people}}',
    copyWhy: 'Copies use their new folder’s permissions, so in {folder} they can also be seen by: {who}.',
    copy: 'Copy anyway',
    uncheckedTitle: 'Who will see this there couldn’t be checked',
    unchecked: 'It couldn’t be checked who can see these in {folder}: {names}.',
  },
  details: {
    label: 'Details',
    title: 'Details',
    close: 'Close the details panel',
    items: 'Items',
    totalSize: 'Total size of the files: {size}',
    open: 'Open',
    properties: 'Properties…',
  },
};
