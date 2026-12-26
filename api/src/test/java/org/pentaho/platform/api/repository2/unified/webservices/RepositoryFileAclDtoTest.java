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



package org.pentaho.platform.api.repository2.unified.webservices;

import jakarta.xml.bind.JAXBContext;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Created by efreitas on 30-07-2018.
 */
public class RepositoryFileAclDtoTest {
  @Test
  public void testDto() {

    RepositoryFileAclDto dto = new RepositoryFileAclDto();
    String idMock = "idMock";
    String ownerMock = "ownerMock";
    String tenantPathMock = "tenantPathMock";
    int ownerTypeMock = 99;
    boolean entriesInheritingMock = true;
    dto.setId( idMock );
    assertEquals( dto.getId(), idMock );
    dto.setOwner( ownerMock );
    assertEquals( dto.getOwner(), ownerMock );
    dto.setTenantPath( tenantPathMock );
    assertEquals( dto.getTenantPath(), tenantPathMock );
    dto.setOwnerType( ownerTypeMock );
    assertEquals( dto.getOwnerType(), ownerTypeMock );
    dto.setEntriesInheriting( entriesInheritingMock );
    assertEquals( dto.isEntriesInheriting(), entriesInheritingMock );
  }

  /** CWBA-1068: setting the entries after inheriting keeps inheriting as it was, whichever order a body gives. */
  @Test
  public void settingTheEntriesLeavesInheritingAsItIs() {
    RepositoryFileAclDto inheriting = new RepositoryFileAclDto();
    inheriting.setEntriesInheriting( true );
    inheriting.setAces( new ArrayList<>() );
    assertTrue( inheriting.isEntriesInheriting() );

    RepositoryFileAclDto own = new RepositoryFileAclDto();
    own.setEntriesInheriting( false );
    own.setAces( List.of( new RepositoryFileAclAceDto() ) );
    assertFalse( own.isEntriesInheriting() );
    assertEquals( 1, own.getAces().size() );

    RepositoryFileAclDto both = new RepositoryFileAclDto();
    both.setAces( new ArrayList<>(), true );
    assertTrue( both.isEntriesInheriting() );
  }

  @Test
  public void anXmlBodyThatInheritsWithNoEntriesStaysInheriting() throws Exception {
    for ( String xml : List.of(
      "<repositoryFileAclDto><entriesInheriting>true</entriesInheriting><owner>admin</owner><ownerType>0</ownerType></repositoryFileAclDto>",
      "<repositoryFileAclDto><aces><recipient>Report Author</recipient><recipientType>1</recipientType>"
        + "<permissions>0</permissions></aces><entriesInheriting>true</entriesInheriting><owner>admin</owner></repositoryFileAclDto>" ) ) {
      RepositoryFileAclDto dto = (RepositoryFileAclDto) JAXBContext.newInstance( RepositoryFileAclDto.class )
        .createUnmarshaller().unmarshal( new StringReader( xml ) );
      assertTrue( dto.isEntriesInheriting(), xml );
    }
    RepositoryFileAclDto own = (RepositoryFileAclDto) JAXBContext.newInstance( RepositoryFileAclDto.class ).createUnmarshaller()
      .unmarshal( new StringReader( "<repositoryFileAclDto><entriesInheriting>false</entriesInheriting><aces><recipient>admin</recipient>"
        + "<recipientType>0</recipientType><permissions>4</permissions></aces><owner>admin</owner></repositoryFileAclDto>" ) );
    assertFalse( own.isEntriesInheriting() );
    assertEquals( 1, own.getAces().size() );
  }
}
