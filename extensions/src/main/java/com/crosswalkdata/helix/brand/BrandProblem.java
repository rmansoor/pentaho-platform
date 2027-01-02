/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One problem with a brand pack, as the API's Validation.Problem (docs/api/brand-v1.openapi.yaml): the field, the rule
 * and a message; for contrast also the theme, the two tokens, the ratio, the required ratio and a suggestion.
 */
public record BrandProblem( String field, String theme, String rule, String message, List<String> tokens,
                            Double ratio, Double required, String suggestion ) {

  public static BrandProblem of( String field, String rule, String message ) {
    return new BrandProblem( field, null, rule, message, null, null, null, null );
  }

  /** As JSON-ready map, leaving out what is not set. */
  public Map<String, Object> toMap() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put( "field", field );
    if ( theme != null ) {
      m.put( "theme", theme );
    }
    m.put( "rule", rule );
    m.put( "message", message );
    if ( tokens != null ) {
      m.put( "tokens", tokens );
    }
    if ( ratio != null ) {
      m.put( "ratio", Math.round( ratio * 100 ) / 100.0 );
    }
    if ( required != null ) {
      m.put( "required", required );
    }
    if ( suggestion != null ) {
      m.put( "suggestion", suggestion );
    }
    return m;
  }
}
