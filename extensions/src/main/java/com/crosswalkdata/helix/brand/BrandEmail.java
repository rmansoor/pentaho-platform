/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.crosswalkdata.platform.email.EmailBrand;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.function.Supplier;

/**
 * The published brand for the server's e-mails (CWBA-1486), found by {@link EmailBrand} through
 * META-INF/services. Name, sender name and footer come from the published pack in its own language (e-mails go to
 * many people); the Helix default gives nulls, so e-mails stay as they were.
 */
public final class BrandEmail implements EmailBrand.Provider {

  private final Supplier<BrandService.Snapshot> published;

  /** For the ServiceLoader: this server's published brand. */
  public BrandEmail() {
    this( () -> BrandService.forServer().published() );
  }

  BrandEmail( Supplier<BrandService.Snapshot> published ) {
    this.published = published;
  }

  private JsonNode brand() {
    BrandService.Snapshot s = published.get();
    return s == null || s.isDefault() || s.pack() == null ? null : s.pack().brand();
  }

  private static String text( JsonNode n ) {
    return n != null && n.isTextual() && !n.asText().isBlank() ? n.asText() : null;
  }

  @Override
  public String productName() {
    JsonNode b = brand();
    return b == null ? null : text( b.path( "name" ) );
  }

  @Override
  public String senderName() {
    JsonNode b = brand();
    return b == null ? null : text( b.path( "email" ).path( "senderName" ) );
  }

  @Override
  public String footer() {
    JsonNode b = brand();
    return b == null ? null : text( b.path( "email" ).path( "footer" ) );
  }
}
