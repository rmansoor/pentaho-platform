/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/**
 * CWBA-1497: the home page's sections, as the brand pack names them (layout.homeSections). Kept apart from the checks
 * (homeLayout.ts), which load only for a user whose brand has a layout, so today's home page adds nothing to the
 * first download.
 */
export const HOME_SECTIONS = ['create', 'quickActions', 'favorites', 'recent', 'output', 'links'] as const;
export type HomeSection = (typeof HOME_SECTIONS)[number];
/** Today's order; the links card (only shown when the brand has links) comes last. */
export const DEFAULT_SECTIONS: HomeSection[] = [...HOME_SECTIONS];
