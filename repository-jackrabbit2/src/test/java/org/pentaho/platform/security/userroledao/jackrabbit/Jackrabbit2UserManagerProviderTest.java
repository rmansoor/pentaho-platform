/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.security.userroledao.jackrabbit;

import org.apache.jackrabbit.core.SessionImpl;
import org.junit.Test;
import org.pentaho.platform.repository2.unified.jcr.sejcr.CredentialsStrategy;
import org.pentaho.platform.repository2.unified.jcr.sejcr.CredentialsStrategySessionFactory;

import javax.jcr.Repository;
import javax.jcr.Session;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.mockito.Mockito.mock;

/** Moved from AbstractJcrBackedUserRoleDaoTest with the session unwrapping (CWBA-182). */
public class Jackrabbit2UserManagerProviderTest {

  @Test
  public void unwrapsTheSessionProxy() {

    CredentialsStrategySessionFactory factory =
        new CredentialsStrategySessionFactory( mock( Repository.class ), mock( CredentialsStrategy.class ) );
    Session sessionProxy = factory.createSessionProxy( mock( SessionImpl.class ) );
    SessionImpl sessionImpl = Jackrabbit2UserManagerProvider.sessionImpl( sessionProxy );
    assertThat( sessionImpl, is( notNullValue() ) );

  }
}
