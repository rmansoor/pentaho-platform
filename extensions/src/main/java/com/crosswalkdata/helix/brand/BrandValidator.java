/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What a pack must pass to be published (CWBA-1480): brand.json fits the schema and every file it names is in the
 * pack. BR-3 (CWBA-1481) adds contrast, images, URLs and the zip rules.
 */
public class BrandValidator {

  /** Errors block Publish; warnings don't. */
  public record Result( List<BrandProblem> errors, List<BrandProblem> warnings ) {
    public boolean ok() {
      return errors.isEmpty();
    }

    public Map<String, Object> toMap() {
      return Map.of( "ok", ok(), "errors", errors.stream().map( BrandProblem::toMap ).toList(),
        "warnings", warnings.stream().map( BrandProblem::toMap ).toList() );
    }
  }

  public Result validate( BrandPack pack ) {
    List<BrandProblem> errors = new ArrayList<>();
    List<BrandProblem> warnings = new ArrayList<>();
    errors.addAll( structure( pack ) );
    return new Result( errors, warnings );
  }

  /** The schema and the named files: what a pack must have to be read at all. */
  public static List<BrandProblem> structure( BrandPack pack ) {
    List<BrandProblem> out = new ArrayList<>( BrandSchema.get().validate( pack.brand() ) );
    if ( out.isEmpty() ) {
      for ( String path : pack.namedFiles() ) {
        if ( !pack.files().containsKey( path ) ) {
          out.add( BrandProblem.of( path, "MISSING_FILE", "brand.json names " + path + ", but the pack has no such file" ) );
        }
      }
    }
    return out;
  }

  /** The schema number of a brand.json, or -1 when it has none. */
  public static int schemaNumber( BrandPack pack ) {
    return pack.brand().path( "schema" ).canConvertToInt() ? pack.brand().path( "schema" ).asInt() : -1;
  }
}
