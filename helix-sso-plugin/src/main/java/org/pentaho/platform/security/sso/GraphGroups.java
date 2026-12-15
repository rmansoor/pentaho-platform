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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

/**
 * The groups of someone who is in more of them than Microsoft Entra ID puts in an ID token, read from
 * Microsoft Graph with the access token of this sign-in (CWBA-355).
 * <p>
 * The token goes only to the Graph address of the registration's cloud: redirects are not followed, a
 * next-page link must stay on that address, and the link the ID token carries ({@code _claim_sources})
 * is not used. It is not kept, and never part of a message.
 * <p>
 * The answer is all of the person's groups or a failure, never a part of them.
 */
class GraphGroups {

  /** Why the groups could not be read; the message is safe to log. */
  static final class Unavailable extends Exception {
    private static final long serialVersionUID = 1L;

    Unavailable( String message ) {
      super( message );
    }
  }

  /** For the whole lookup, every page included: someone is waiting to be signed in. */
  static final Duration TIME_LIMIT = Duration.ofSeconds( 10 );
  /** Groups, directory roles and administrative units together. */
  static final int MAX_MEMBERSHIPS = 5000;
  static final int MAX_ANSWER_BYTES = 4 * 1024 * 1024;
  private static final int PAGE_SIZE = 999;
  private static final ObjectMapper JSON = new ObjectMapper();

  private final Function<SsoSettings.Registration, URI> address;
  private final Duration timeLimit;
  private final int maxMemberships;
  private final int maxAnswerBytes;
  private final HttpClient client = HttpClient.newBuilder().connectTimeout( Duration.ofSeconds( 3 ) )
    .followRedirects( HttpClient.Redirect.NEVER ).build();

  GraphGroups() {
    this( r -> URI.create( "https://" + r.graphHost ), TIME_LIMIT, MAX_MEMBERSHIPS, MAX_ANSWER_BYTES );
  }

  GraphGroups( Function<SsoSettings.Registration, URI> address, Duration timeLimit, int maxMemberships, int maxAnswerBytes ) {
    this.address = address;
    this.timeLimit = timeLimit;
    this.maxMemberships = maxMemberships;
    this.maxAnswerBytes = maxAnswerBytes;
  }

  /**
   * The object ids of every group the person is in, directly or through other groups.
   *
   * @param accessToken this sign-in's access token
   * @param who         the person the ID token is about: the access token must be theirs
   */
  Set<String> groupsOf( SsoSettings.Registration r, String accessToken, EntraIdentity who ) throws Unavailable {
    if ( accessToken == null || who == null ) {
      throw new Unavailable( "the sign-in has no access token, or no tid and oid" );
    }
    long deadline = System.nanoTime() + timeLimit.toNanos();
    URI graph = address.apply( r );
    JsonNode me = get( graph.resolve( "/v1.0/me?$select=id" ), accessToken, deadline );
    if ( !who.oid().equals( me.path( "id" ).asText( "" ).toLowerCase( Locale.ROOT ) ) ) {
      throw new Unavailable( "the access token belongs to another account than the ID token" );
    }

    Set<String> groups = new LinkedHashSet<>();
    Set<URI> read = new LinkedHashSet<>();
    int memberships = 0;
    URI page = graph.resolve( "/v1.0/me/transitiveMemberOf?$select=id&$top=" + PAGE_SIZE );
    while ( page != null ) {
      if ( !read.add( page ) ) {
        throw new Unavailable( "Microsoft Graph's list of groups repeats a page" );
      }
      JsonNode answer = get( page, accessToken, deadline );
      JsonNode members = answer.path( "value" );
      if ( !members.isArray() ) {
        throw new Unavailable( "Microsoft Graph's answer has no list of groups" );
      }
      memberships += members.size();
      if ( memberships > maxMemberships ) {
        throw new Unavailable( "the user has more than " + maxMemberships + " memberships" );
      }
      for ( JsonNode member : members ) {
        String id = member.path( "id" ).asText( "" );
        String type = member.path( "@odata.type" ).asText( "" );
        if ( type.isEmpty() ) {
          throw new Unavailable( "Microsoft Graph's answer does not say what a membership is" );
        }
        if ( "#microsoft.graph.group".equals( type ) ) {
          if ( !EntraIdentity.isGuid( id ) ) {
            throw new Unavailable( "Microsoft Graph's answer has a group without an id" );
          }
          groups.add( id.toLowerCase( Locale.ROOT ) );
        }
      }
      page = nextPage( answer, graph );
    }
    return groups;
  }

  private static URI nextPage( JsonNode answer, URI graph ) throws Unavailable {
    JsonNode link = answer.path( "@odata.nextLink" );
    if ( link.isMissingNode() || link.isNull() ) {
      return null;
    }
    URI next;
    try {
      next = URI.create( link.asText() );
    } catch ( IllegalArgumentException e ) {
      next = null;
    }
    if ( next == null || next.getRawUserInfo() != null || !graph.getScheme().equalsIgnoreCase( next.getScheme() )
      || !graph.getHost().equalsIgnoreCase( next.getHost() ) || graph.getPort() != next.getPort() ) {
      throw new Unavailable( "Microsoft Graph's next-page link leaves " + graph.getHost() );
    }
    return next;
  }

  private JsonNode get( URI uri, String accessToken, long deadline ) throws Unavailable {
    HttpRequest request;
    try {
      request = HttpRequest.newBuilder( uri ).header( "Authorization", "Bearer " + accessToken )
        .header( "Accept", "application/json" ).GET().build();
    } catch ( IllegalArgumentException e ) {
      // the JDK's message quotes the header's value, which is the token
      throw new Unavailable( "the access token cannot be sent" );
    }
    CompletableFuture<HttpResponse<byte[]>> call = client.sendAsync( request, info -> new Limited( maxAnswerBytes ) );
    HttpResponse<byte[]> response;
    try {
      response = call.get( Math.max( 0, deadline - System.nanoTime() ), TimeUnit.NANOSECONDS );
    } catch ( TimeoutException e ) {
      call.cancel( true );
      throw new Unavailable( "no complete answer from Microsoft Graph within " + timeLimit.toMillis() + " ms" );
    } catch ( InterruptedException e ) {
      call.cancel( true );
      Thread.currentThread().interrupt();
      throw new Unavailable( "interrupted while asking Microsoft Graph" );
    } catch ( ExecutionException e ) {
      throw new Unavailable( "could not read from Microsoft Graph at " + uri.getHost() + " ("
        + e.getCause().getClass().getSimpleName() + ")" );
    }
    JsonNode answer;
    try {
      answer = JSON.readTree( response.body() );
    } catch ( IOException e ) {
      answer = null;
    }
    if ( response.statusCode() != 200 ) {
      // only the status and Graph's short error code: the rest of the answer can be anything
      String code = answer == null ? "" : answer.path( "error" ).path( "code" ).asText( "" );
      throw new Unavailable( "Microsoft Graph answered " + response.statusCode()
        + ( code.matches( "[A-Za-z0-9_.]{1,64}" ) ? " " + code : "" ) );
    }
    if ( answer == null || !answer.isObject() ) {
      throw new Unavailable( "Microsoft Graph's answer is not a JSON object" );
    }
    return answer;
  }

  /** The body as bytes, given up as soon as it is longer than the limit. */
  private static final class Limited implements HttpResponse.BodySubscriber<byte[]> {
    private final int limit;
    private final CompletableFuture<byte[]> body = new CompletableFuture<>();
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private Flow.Subscription subscription;

    Limited( int limit ) {
      this.limit = limit;
    }

    @Override
    public CompletionStage<byte[]> getBody() {
      return body;
    }

    @Override
    public void onSubscribe( Flow.Subscription s ) {
      subscription = s;
      s.request( Long.MAX_VALUE );
    }

    @Override
    public void onNext( List<ByteBuffer> buffers ) {
      for ( ByteBuffer buffer : buffers ) {
        if ( body.isDone() ) {
          return;
        }
        if ( out.size() + buffer.remaining() > limit ) {
          subscription.cancel();
          body.completeExceptionally( new IOException( "answer too long" ) );
          return;
        }
        byte[] bytes = new byte[ buffer.remaining() ];
        buffer.get( bytes );
        out.write( bytes, 0, bytes.length );
      }
    }

    @Override
    public void onError( Throwable t ) {
      body.completeExceptionally( t );
    }

    @Override
    public void onComplete() {
      body.complete( out.toByteArray() );
    }
  }
}
