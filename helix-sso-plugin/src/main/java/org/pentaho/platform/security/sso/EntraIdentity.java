/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/
package org.pentaho.platform.security.sso;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Who a Microsoft Entra ID token is about: the directory ({@code tid}) and the account in it
 * ({@code oid}), lower case. Both are immutable and chosen by Microsoft, unlike
 * {@code preferred_username}, which each organization chooses and may change or reuse (CWBA-368).
 */
record EntraIdentity( String tid, String oid ) {

  private static final Pattern GUID =
    Pattern.compile( "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}" );
  private static final Comparator<FederatedUser> LATEST =
    Comparator.comparing( FederatedUser::getLastSignIn, Comparator.nullsFirst( Comparator.naturalOrder() ) );

  static boolean isGuid( String value ) {
    return value != null && GUID.matcher( value ).matches();
  }

  /**
   * The identity in a validated token's claims, or null when {@code tid} or {@code oid} is missing
   * ({@code oid} needs the {@code profile} scope).
   *
   * @throws SignInRules.Refused when one is there but is not a GUID: Entra never sends that
   */
  static EntraIdentity of( Map<String, Object> tokenClaims ) {
    String tid = guid( tokenClaims, "tid" );
    String oid = guid( tokenClaims, "oid" );
    return tid == null || oid == null ? null : new EntraIdentity( tid, oid );
  }

  private static String guid( Map<String, Object> claims, String name ) {
    Object value = claims.get( name );
    if ( value == null ) {
      return null;
    }
    if ( !( value instanceof String s ) || !isGuid( s ) ) {
      throw new SignInRules.Refused( HelixOidcUserService.INVALID_ENTRA_IDENTITY, "the token's '" + name + "' is not a GUID" );
    }
    return s.toLowerCase( Locale.ROOT );
  }

  /**
   * The SSO user this person already is, whatever user name the token carries; null when they have none.
   * <ol>
   * <li>The user bound to this {@code tid} and {@code oid}.</li>
   * <li>Else a user bound by {@code sub} only (before CWBA-368). Entra makes {@code sub} from the
   *     application, the tenant and the account, so another tenant cannot send it.</li>
   * </ol>
   * A token without {@code tid} or {@code oid} may match a fully bound user by {@code sub} only with a
   * single-tenant registration, whose issuer already fixes the tenant.
   *
   * @param who  the token's identity, or null when incomplete
   * @param name the token's user name: preferred when several users are the same person (renamed before
   *             CWBA-368), otherwise the latest to sign in
   */
  static FederatedUser find( FederatedUserStore store, SsoSettings.Registration r, EntraIdentity who, String sub, String name ) {
    if ( who != null ) {
      FederatedUser bound = pick( store.matching( u -> r.id.equals( u.getIdp() )
        && who.tid.equals( u.getTid() ) && who.oid.equals( u.getOid() ) ), name );
      if ( bound != null ) {
        return bound;
      }
    }
    if ( sub == null ) {
      return null;
    }
    boolean subIsEnough = who == null && !r.entraMultiTenant();
    return pick( store.matching( u -> r.id.equals( u.getIdp() ) && sub.equals( u.getSub() )
      && ( u.getOid() == null || subIsEnough ) ), name );
  }

  private static FederatedUser pick( List<FederatedUser> same, String name ) {
    return same.stream().filter( u -> u.getName().equals( name ) ).findFirst()
      .orElseGet( () -> same.stream().max( LATEST ).orElse( null ) );
  }
}
