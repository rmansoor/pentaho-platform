/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.repository2.unified.jcr.sejcr;

import com.google.common.base.Ticker;

import javax.jcr.Repository;
import javax.jcr.RepositoryException;
import javax.jcr.Session;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A mock repository that records the sessions it creates, and a clock the tests move by hand. */
class SessionFakes {

  static class TestTicker extends Ticker {
    private final AtomicLong nanos = new AtomicLong();

    @Override public long read() {
      return nanos.get();
    }

    void advanceSeconds( long seconds ) {
      nanos.addAndGet( TimeUnit.SECONDS.toNanos( seconds ) );
    }
  }

  /** A mock session that is live until it is logged out. */
  static class FakeSession {
    final Session session = mock( Session.class );
    final AtomicBoolean live = new AtomicBoolean( true );
    final AtomicInteger logouts = new AtomicInteger();

    FakeSession() {
      when( session.isLive() ).thenAnswer( i -> live.get() );
      doAnswer( i -> {
        logouts.incrementAndGet();
        live.set( false );
        return null;
      } ).when( session ).logout();
    }
  }

  final Repository repository = mock( Repository.class );
  final List<FakeSession> created = new CopyOnWriteArrayList<>();

  SessionFakes() {
    try {
      when( repository.login( any(), any() ) ).thenAnswer( i -> {
        FakeSession fake = new FakeSession();
        created.add( fake );
        return fake.session;
      } );
    } catch ( RepositoryException e ) {
      throw new IllegalStateException( e );
    }
  }

  /** The record of the real session behind a handed-out session. */
  FakeSession fakeOf( Session handedOut ) {
    PooledSessionLoan loan = PooledSessionLoan.of( handedOut );
    Session target = loan != null ? loan.getRawSession() : handedOut;
    for ( FakeSession fake : created ) {
      if ( fake.session == target ) {
        return fake;
      }
    }
    throw new IllegalArgumentException( "Not a session of this repository: " + handedOut );
  }
}
