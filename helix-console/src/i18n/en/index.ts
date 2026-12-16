import { common } from './common';
import { shell } from './shell';
import { files } from './files';
import { home } from './home';
import { schedules } from './schedules';
import { datasources } from './datasources';
import { refresh } from './cache-refresh';

/**
 * The English catalog: the source every other language translates. These texts are in the first
 * download; ./admin and ./datasets load with their areas (AREAS in ../index.ts).
 */
export const en = { common, shell, files, home, schedules, datasources, admin: { refresh } };
