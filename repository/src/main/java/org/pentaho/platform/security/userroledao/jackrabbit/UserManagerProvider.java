/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.security.userroledao.jackrabbit;

import java.security.Principal;

import javax.jcr.RepositoryException;
import javax.jcr.Session;

import org.apache.jackrabbit.api.security.user.User;
import org.apache.jackrabbit.api.security.user.UserManager;
import org.pentaho.platform.api.mt.ITenant;

/**
 * What {@link AbstractJcrBackedUserRoleDao} needs from the repository engine to keep Pentaho's users and roles
 * (CWBA-121): everything else it does through the standard Jackrabbit user API. {@link Jackrabbit2UserManagerProvider}
 * is the default; the Oak backend has its own.
 */
public interface UserManagerProvider {

  /** The user manager to use for a tenant's users and roles. */
  UserManager getUserManager( ITenant tenant, Session session ) throws RepositoryException;

  /**
   * The intermediate path new users and roles of a tenant are created at, relative to the user manager's users or
   * groups folder; empty if the user manager is already scoped to the tenant.
   */
  String getIntermediatePath( ITenant tenant );

  /** The JCR name of the property holding a user's or role's principal name ({@code rep:principalName}). */
  String getPrincipalNameProperty( Session session ) throws RepositoryException;

  /**
   * The password hash stored for a user, as Pentaho's password encoder (DefaultPentahoPasswordEncoder) checks it; null
   * if none.
   */
  String getStoredPassword( User user ) throws RepositoryException;

  /**
   * Called after a user is created with, or changed to, this password (which Pentaho has usually hashed already, with
   * DefaultPentahoPasswordEncoder): makes sure it is stored as given, not hashed again. Before the session is saved.
   */
  void storePassword( User user, String password, Session session ) throws RepositoryException;

  /**
   * Called at the end of each DAO change to users or roles that does not save the session itself. Jackrabbit 2's user
   * manager persists every change at once (auto-save), and Pentaho's code relies on that; Oak's does not, and Oak has
   * no XA transactions to commit them either, so there the session is saved.
   */
  void persist( Session session ) throws RepositoryException;

  /** A principal with this name, for creating users and roles. */
  Principal createPrincipal( String name );
}
