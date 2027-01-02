/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What a pack must pass to be published (CWBA-1480, CWBA-1481): brand.json fits the schema and every file it names is
 * in the pack; links are https (or this server) without user names; stored images are PNG or JPEG within the limits;
 * uploaded fonts are checked as WOFF2; text contrast 4.5:1 (errors) and non-text contrast 3:1 (warnings) in every
 * theme the pack changes. Only errors block Publish.
 */
public class BrandValidator {

  private final com.fasterxml.jackson.databind.JsonNode tokenMap;
  /** The server's roles, for the navigation rules' warnings (CWBA-1498); null or failing: no role warnings. */
  private volatile java.util.function.Supplier<java.util.Collection<String>> roles;

  public BrandValidator() {
    this( BrandService.loadTokenMap() );
  }

  public BrandValidator( com.fasterxml.jackson.databind.JsonNode tokenMap ) {
    this.tokenMap = tokenMap;
  }

  /** Where the server's role names come from (CWBA-1498); null for none. */
  public BrandValidator withRoles( java.util.function.Supplier<java.util.Collection<String>> roles ) {
    this.roles = roles;
    return this;
  }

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
    if ( !errors.isEmpty() ) {
      // the rest needs a brand.json that fits the schema
      return new Result( errors, warnings );
    }
    BrandUrls.check( pack.brand(), errors );
    BrandNav.check( pack.brand(), errors, warnings, knownRoles() );
    for ( Map.Entry<String, byte[]> f : pack.files().entrySet() ) {
      if ( pack.namedFiles().contains( f.getKey() ) ) {
        errors.addAll( BrandImages.checkStored( f.getKey(), f.getValue() ) );
      }
    }
    BrandContrast.check( pack.brand(), tokenMap, errors, warnings );
    return new Result( errors, warnings );
  }

  private java.util.Collection<String> knownRoles() {
    java.util.function.Supplier<java.util.Collection<String>> r = roles;
    if ( r == null ) {
      return null;
    }
    try {
      return r.get();
    } catch ( RuntimeException e ) {
      // LDAP or the role service down: say nothing about roles rather than warn about every one
      return null;
    }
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
