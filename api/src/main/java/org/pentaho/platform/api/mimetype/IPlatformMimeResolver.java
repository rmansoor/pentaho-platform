/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/



package org.pentaho.platform.api.mimetype;

import org.pentaho.platform.api.repository2.unified.IPlatformImportBundle;

import java.util.Collections;
import java.util.Set;

/**
 * Implementations of this class compute mime-types based on the given IPlatformImportBundle.
 * <p/>
 * Author: tkafalas 4/1/2015
 */
public interface IPlatformMimeResolver {
  String resolveMimeForBundle( IPlatformImportBundle bundle );

  String resolveMimeForFileName( String fileName );

  IMimeType resolveMimeTypeForFileName( String fileName );

  void addMimeType( IMimeType mimeType );

  /**
   * The file extensions this resolver knows, as they are matched (CWBA-1019): what an import accepts. Empty when the
   * resolver can't list them.
   */
  default Set<String> getExtensions() {
    return Collections.emptySet();
  }
}
