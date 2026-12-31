/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.samples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import com.crosswalkdata.platform.web.legacysamples.LegacySamples;

/**
 * The Legacy samples dialog's second set (CWBA-1124): the 1.0 business samples (Meridian Health, Flowboard SaaS, Retail)
 * that the first-start import (samples.zip) put on servers before the samples packages. Business by business, with the
 * old samples' rules ({@link LegacySamples}); a business whose samples package is installed is left to the package. Each
 * names its database (CWBA-1122), served as a legacy database where its files exist; no users.
 */
public final class BusinessSamples {

  /** The set's name, for {@code ?set=} of {@code /system/legacy-samples}. */
  public static final String SET = "business-1.0";
  /** The resource the sets come from, written by .github/business-samples-manifest.py from the packages' layout. */
  static final String MANIFEST = "business-samples-1.0-manifest.json";
  static final String PACKAGE_INSTALLED = "its samples package is installed, which looks after these samples: stays";

  /** One business: its samples package's id and what the 1.0 samples shipped of it. */
  public record Business( String packageId, String name, LegacySamples.Manifest manifest ) {
  }

  private BusinessSamples() {
  }

  /** The businesses of {@value #MANIFEST}. */
  public static List<Business> shipped() {
    try ( InputStream in = BusinessSamples.class.getResourceAsStream( MANIFEST ) ) {
      if ( in == null ) {
        throw new IllegalStateException( MANIFEST + " is missing from the server" );
      }
      return parse( new ObjectMapper().readTree( in ) );
    } catch ( IOException e ) {
      throw new UncheckedIOException( e );
    }
  }

  static List<Business> parse( JsonNode j ) {
    List<Business> out = new ArrayList<>();
    for ( JsonNode s : j.path( "sets" ) ) {
      out.add( new Business( s.path( "package" ).asText(), s.path( "business" ).asText(), LegacySamples.Manifest.parse( s ) ) );
    }
    return out;
  }

  /**
   * The preview ({@code remove} false), or the removal of what goes (unless {@code dryRun}): one business at a time; one
   * whose package is installed is a single {@code package} item that stays.
   */
  public static LegacySamples.Report run( LegacySamples.Environment env, List<Business> businesses,
                                          Predicate<String> packageInstalled, boolean remove, boolean dryRun ) {
    List<LegacySamples.Item> items = new ArrayList<>();
    boolean applied = false;
    for ( Business b : businesses ) {
      if ( packageInstalled.test( b.packageId() ) ) {
        items.add( new LegacySamples.Item( "package", b.packageId(), false, PACKAGE_INSTALLED ) );
        continue;
      }
      LegacySamples one = new LegacySamples( env, b.manifest() );
      LegacySamples.Report r = remove ? one.remove( dryRun ) : one.preview();
      items.addAll( r.items() );
      applied |= r.applied();
    }
    return new LegacySamples.Report( items, !remove || dryRun, applied );
  }
}
