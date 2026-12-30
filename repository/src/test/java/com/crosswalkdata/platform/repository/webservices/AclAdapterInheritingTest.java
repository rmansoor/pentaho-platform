/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.repository.webservices;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclAceDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclDto;
import org.pentaho.platform.repository2.unified.webservices.RepositoryFileAclAdapter;

/** CWBA-958: the ACL a client sends is read with the inheriting it says, whether or not entries come with it. */
public class AclAdapterInheritingTest {

  @Test
  public void inheritingWithItsOldEntriesStillInItInherits() {
    RepositoryFileAcl acl = new RepositoryFileAclAdapter().unmarshal( dto( true, ace( "suzy", 0 ), ace( "pat", 0 ) ) );
    assertTrue( acl.isEntriesInheriting() );
  }

  @Test
  public void ownEntriesWithInheritingOffStayOff() {
    RepositoryFileAcl acl = new RepositoryFileAclAdapter().unmarshal( dto( false, ace( "suzy", 0 ) ) );
    assertFalse( acl.isEntriesInheriting() );
    assertEquals( 1, acl.getAces().size() );
  }

  @Test
  public void inheritingWithNoEntriesInherits() {
    assertTrue( new RepositoryFileAclAdapter().unmarshal( dto( true ) ).isEntriesInheriting() );
  }

  @Test
  public void noEntriesWithInheritingOffStaysOff() {
    assertFalse( new RepositoryFileAclAdapter().unmarshal( dto( false ) ).isEntriesInheriting() );
  }

  private static RepositoryFileAclDto dto( boolean inheriting, RepositoryFileAclAceDto... aces ) {
    RepositoryFileAclDto dto = new RepositoryFileAclDto();
    dto.setId( "f1" );
    dto.setOwner( "admin" );
    dto.setOwnerType( 0 );
    dto.setAces( Arrays.asList( aces ), inheriting );
    return dto;
  }

  private static RepositoryFileAclAceDto ace( String user, int permission ) {
    RepositoryFileAclAceDto ace = new RepositoryFileAclAceDto();
    ace.setRecipient( user );
    ace.setRecipientType( 0 );
    ace.setPermissions( Collections.singletonList( permission ) );
    return ace;
  }
}
