/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.webservices;

import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;

import static org.junit.Assert.assertEquals;

/** CWBA-1020: a sharing change in words, for the audit trail. */
public class AclChangeTest {

  private static RepositoryFileAcl.Builder acl( String owner, boolean inheriting ) {
    return new RepositoryFileAcl.Builder( new RepositoryFileSid( owner ) ).entriesInheriting( inheriting );
  }

  @Test
  public void namesAddedChangedAndRemovedEntries() {
    RepositoryFileAcl before = acl( "pat", false )
      .ace( new RepositoryFileSid( "Sales", RepositoryFileSid.Type.ROLE ), RepositoryFilePermission.READ )
      .ace( new RepositoryFileSid( "sam" ), RepositoryFilePermission.READ ).build();
    RepositoryFileAcl after = acl( "pat", false )
      .ace( new RepositoryFileSid( "Sales", RepositoryFileSid.Type.ROLE ), RepositoryFilePermission.READ,
        RepositoryFilePermission.WRITE )
      .ace( new RepositoryFileSid( "Finance", RepositoryFileSid.Type.ROLE ), RepositoryFilePermission.ALL ).build();
    assertEquals( "changed Sales: read → read, write; added Finance (all); removed sam",
      AclChange.describe( before, after ) );
  }

  @Test
  public void namesOwnerAndInheritance() {
    assertEquals( "owner pat → sam; inherits from its folder",
      AclChange.describe( acl( "pat", false ).build(), acl( "sam", true ).build() ) );
    assertEquals( "no change", AclChange.describe( acl( "pat", true ).build(), acl( "pat", true ).build() ) );
  }
}
