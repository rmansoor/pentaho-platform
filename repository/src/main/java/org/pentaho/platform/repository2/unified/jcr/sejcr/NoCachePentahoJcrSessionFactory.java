/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU General Public License, version 2 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/gpl-2.0.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 *
 * Copyright (c) 2002-2018 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.repository2.unified.jcr.sejcr;

import com.google.common.base.Ticker;

import javax.jcr.Credentials;
import javax.jcr.Repository;
import javax.jcr.RepositoryException;
import javax.jcr.Session;

/**
 * JCR Session factory which creates a new session for every request. The session is handed out as a single loan: it is
 * logged out when that loan is given back.
 *
 * Created by nbaker on 6/9/14.
 */
public class NoCachePentahoJcrSessionFactory implements PentahoJcrSessionFactory {

  private Repository repository;
  private String workspaceName;
  private final Ticker ticker;

  public NoCachePentahoJcrSessionFactory( Repository repository, String workspaceName ) {
    this( repository, workspaceName, Ticker.systemTicker() );
  }

  NoCachePentahoJcrSessionFactory( Repository repository, String workspaceName, Ticker ticker ) {
    this.repository = repository;
    this.workspaceName = workspaceName;
    this.ticker = ticker;
  }

  @Override public Session getSession( Credentials credentials ) throws RepositoryException {
    return newUnsharedLoan( credentials );
  }

  /** Logs in a new session and lends it once. The session is logged out when the loan is given back. */
  protected final Session newUnsharedLoan( Credentials credentials ) throws RepositoryException {
    PooledSession pooled = new PooledSession( this, login( credentials ), ticker, null );
    Session loan = pooled.lendUnshared();
    pooled.retire( false );
    return loan;
  }

  /** Logs in a new, real session. */
  protected Session login( Credentials credentials ) throws RepositoryException {
    return repository.login( credentials, workspaceName );
  }
}
