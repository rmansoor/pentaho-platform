/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.repository2.unified.jcr.sejcr;

import javax.jcr.Session;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One loan of a pooled session. The session handed out is a thin proxy around the real session. Calling
 * {@code logout()} on it gives the loan back instead of closing the session. Giving a loan back twice has no further
 * effect.
 */
final class PooledSessionLoan implements InvocationHandler {
  private final PooledSession pooled;
  private final AtomicBoolean returned = new AtomicBoolean();
  private final Session proxy;

  PooledSessionLoan( PooledSession pooled ) {
    this.pooled = pooled;
    this.proxy = (Session) Proxy.newProxyInstance( PooledSessionLoan.class.getClassLoader(),
      new Class<?>[] { Session.class }, this );
  }

  Session getProxy() {
    return proxy;
  }

  /** Gives the loan back. Only the first call has an effect. */
  void giveBack() {
    if ( returned.compareAndSet( false, true ) ) {
      pooled.release();
    }
  }

  /** The transaction that owned this session has ended: the session leaves the pool, then the loan is given back. */
  void endTransaction() {
    pooled.endOwner();
    giveBack();
  }

  boolean isFrom( Object pool ) {
    return pool != null && pooled.getPool() == pool;
  }

  PooledSession getPooled() {
    return pooled;
  }

  Session getRawSession() {
    return pooled.getSession();
  }

  /**
   * @return the loan behind a session handed out by a pooled factory, looking through the proxy of
   * {@link CredentialsStrategySessionFactory}; null for any other session
   */
  static PooledSessionLoan of( Session session ) {
    if ( session != null && Proxy.isProxyClass( session.getClass() ) ) {
      InvocationHandler handler = Proxy.getInvocationHandler( session );
      if ( handler instanceof PooledSessionLoan ) {
        return (PooledSessionLoan) handler;
      }
      if ( handler instanceof CredentialsStrategySessionFactory.LogoutSuppressingInvocationHandler ) {
        return ( (CredentialsStrategySessionFactory.LogoutSuppressingInvocationHandler) handler ).getPooledLoan();
      }
    }
    return null;
  }

  /** @return the real session behind a loan, or the session itself when it is not a loan */
  static Session unwrap( Session session ) {
    PooledSessionLoan loan = session != null && Proxy.isProxyClass( session.getClass() )
      && Proxy.getInvocationHandler( session ) instanceof PooledSessionLoan
      ? (PooledSessionLoan) Proxy.getInvocationHandler( session ) : null;
    return loan != null ? loan.getRawSession() : session;
  }

  @Override public Object invoke( Object proxyObject, Method method, Object[] args ) throws Throwable {
    switch ( method.getName() ) {
      case "logout":
        if ( method.getParameterCount() == 0 ) {
          giveBack();
          return null;
        }
        break;
      case "equals":
        if ( method.getParameterCount() == 1 ) {
          return proxyObject == args[ 0 ];
        }
        break;
      case "hashCode":
        if ( method.getParameterCount() == 0 ) {
          return System.identityHashCode( proxyObject );
        }
        break;
      case "toString":
        if ( method.getParameterCount() == 0 ) {
          return "Loan of " + pooled.getSession();
        }
        break;
      default:
        break;
    }
    try {
      return method.invoke( pooled.getSession(), args );
    } catch ( InvocationTargetException e ) {
      throw e.getTargetException();
    }
  }
}
