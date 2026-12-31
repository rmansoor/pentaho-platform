/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.api.audit;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One entry of the audit trail (CWBA-1020). Text is cut to the column sizes; see {@link IAuditLog} for what must never
 * be recorded.
 */
public final class AuditEvent {

  /** A sign-in or sign-in attempt (form, SSO, API key). */
  public static final String SIGN_IN = "sign-in";
  public static final String SIGN_OUT = "sign-out";
  /** A file or folder's sharing, owner or inheritance changed. */
  public static final String PERMISSION = "permission";
  /** Users, roles, memberships, system permissions, passwords reset; reading or exporting the audit. */
  public static final String SECURITY = "security";
  /** A file uploaded, imported, saved over another or published. */
  public static final String PUBLISH = "publish";
  /** A file moved to the trash, deleted for good, or restored. */
  public static final String DELETE = "delete";

  /** The actor of a refused sign-in whose name isn't an existing user. */
  public static final String UNKNOWN_USER = "unknown user";

  public static final int MAX_ACTOR = 255;
  public static final int MAX_TARGET = 1000;
  public static final int MAX_DETAIL = 1000;
  public static final int MAX_CLIENT_IP = 64;

  /** A type is a short lower-case word with dashes, so plugins can add their own ("dataset-publish"). */
  private static final Pattern TYPE = Pattern.compile( "[a-z][a-z0-9-]{0,31}" );

  /** What came of the action. */
  public enum Outcome {
    OK, REFUSED, FAILED;

    public String code() {
      return name().toLowerCase( java.util.Locale.ROOT );
    }
  }

  private final long at;
  private final String type;
  private final Outcome outcome;
  private final String actor;
  private final String target;
  private final String detail;
  private final String clientIp;

  private AuditEvent( Builder b ) {
    this.at = b.at;
    this.type = b.type;
    this.outcome = b.outcome;
    this.actor = cut( b.actor, MAX_ACTOR );
    this.target = cut( b.target, MAX_TARGET );
    this.detail = cut( b.detail, MAX_DETAIL );
    this.clientIp = cut( b.clientIp, MAX_CLIENT_IP );
  }

  /** An event of this type, now, that went well; set the rest on the builder. */
  public static Builder of( String type ) {
    return new Builder( type );
  }

  public long getAt() {
    return at;
  }

  public String getType() {
    return type;
  }

  public Outcome getOutcome() {
    return outcome;
  }

  public String getActor() {
    return actor;
  }

  public String getTarget() {
    return target;
  }

  public String getDetail() {
    return detail;
  }

  public String getClientIp() {
    return clientIp;
  }

  /** Text without control characters, cut to {@code max} characters (with an ellipsis when cut). */
  static String cut( String text, int max ) {
    if ( text == null ) {
      return null;
    }
    String clean = text.replaceAll( "[\\p{Cntrl}&&[^\\t]]", " " ).trim();
    return clean.length() <= max ? clean : clean.substring( 0, max - 1 ) + "…";
  }

  @Override
  public String toString() {
    return type + " " + outcome.code() + " actor=" + actor + " target=" + target
      + ( detail == null ? "" : " detail=" + detail );
  }

  public static final class Builder {
    private final String type;
    private long at = System.currentTimeMillis();
    private Outcome outcome = Outcome.OK;
    private String actor;
    private String target;
    private String detail;
    private String clientIp;

    private Builder( String type ) {
      if ( type == null || !TYPE.matcher( type ).matches() ) {
        throw new IllegalArgumentException( "an audit type is a short lower-case word: " + type );
      }
      this.type = type;
    }

    public Builder at( long epochMillis ) {
      this.at = epochMillis;
      return this;
    }

    public Builder outcome( Outcome outcome ) {
      this.outcome = Objects.requireNonNull( outcome );
      return this;
    }

    public Builder actor( String actor ) {
      this.actor = actor;
      return this;
    }

    public Builder target( String target ) {
      this.target = target;
      return this;
    }

    public Builder detail( String detail ) {
      this.detail = detail;
      return this;
    }

    public Builder clientIp( String clientIp ) {
      this.clientIp = clientIp;
      return this;
    }

    public AuditEvent build() {
      return new AuditEvent( this );
    }
  }
}
