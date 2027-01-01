/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.crosswalkdata.platform.brand.PublishedBrand;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The published brand for plugins' server-side code (CWBA-1509), found by {@link PublishedBrand#current()} through
 * META-INF/services. Public fields only, in the pack's own language; the Helix default gives Helix's own.
 */
public final class BrandPublished implements PublishedBrand.Provider {

  /** {@link PublishedBrand#COLOR_KEYS} and the light token each comes from. */
  static final Map<String, String> TOKENS = Map.of( "accent", "--hx-accent", "bg", "--hx-bg", "surface",
    "--hx-surface", "fg", "--hx-fg", "fgMuted", "--hx-fg-muted", "border", "--hx-border" );

  private final Supplier<BrandService> service;

  /** For the ServiceLoader: this server's brand. */
  public BrandPublished() {
    this( BrandService::forServer );
  }

  BrandPublished( Supplier<BrandService> service ) {
    this.service = service;
  }

  @Override
  public PublishedBrand published() {
    BrandService s = service.get();
    BrandService.Snapshot snap = s.published();
    if ( snap == null || snap.isDefault() || snap.pack() == null ) {
      return PublishedBrand.helix();
    }
    JsonNode b = snap.pack().brand();
    Map<String, String> light = BrandTokens.of( b, s.tokenMap() ).derive( "light" );
    Map<String, String> colors = new LinkedHashMap<>();
    TOKENS.forEach( ( key, token ) -> colors.put( key, light.get( token ) ) );
    List<String> chart = new ArrayList<>();
    b.path( "colors" ).path( "chart" ).forEach( n -> chart.add( n.asText() ) );
    JsonNode sans = b.path( "fonts" ).path( "sans" );
    return PublishedBrand.of( text( b.path( "name" ) ), text( b.path( "shortName" ) ), colors, chart,
      sans.isTextual() ? sans.asText() : null, logo( snap, b, "wordmarkLight" ), logo( snap, b, "mark" ),
      text( b.path( "reports" ).path( "pdfCreator" ) ),
      logo( snap, b, b.path( "reports" ).path( "companyLogo" ).asText( "pdf" ) ) );
  }

  /** A logo slot's file as PNG or JPEG (an SVG logo gives its PNG drawing); null when the slot is empty. */
  private static PublishedBrand.Logo logo( BrandService.Snapshot snap, JsonNode b, String slot ) {
    JsonNode path = b.path( "logos" ).path( slot );
    return path.isTextual() ? PublishedBrand.Logo.of( snap.raster( path.asText() ) ) : null;
  }

  private static String text( JsonNode n ) {
    return n.isTextual() ? n.asText() : null;
  }
}
