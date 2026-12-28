/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import org.glassfish.jersey.jackson.internal.jackson.jaxrs.json.JacksonJaxbJsonProvider;
import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclDto;

import jakarta.ws.rs.core.MediaType;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * CWBA-1068: a permissions body is read as it says, whatever the order of its fields. "entriesInheriting": true
 * followed by "aces" used to be read as not inheriting, because the entries setter turned inheriting off.
 */
public class AclJsonBodyTest {

  @Test
  public void inheritingWithNoEntriesStaysInheriting() throws Exception {
    assertTrue( read( "{\"owner\":\"admin\",\"ownerType\":0,\"entriesInheriting\":true,\"aces\":[]}" ).isEntriesInheriting() );
  }

  @Test
  public void inheritingStaysInheritingWhicheverComesFirst() throws Exception {
    assertTrue( read( "{\"aces\":[],\"entriesInheriting\":true,\"owner\":\"admin\"}" ).isEntriesInheriting() );
    assertTrue( read( "{\"entriesInheriting\":true,\"aces\":[{\"recipient\":\"Report Author\",\"recipientType\":1,"
      + "\"permissions\":[0]}],\"owner\":\"admin\"}" ).isEntriesInheriting() );
  }

  @Test
  public void whatTheConsoleSendsIsReadAsItShows() throws Exception {
    // inheriting: no entries at all
    assertTrue( read( "{\"owner\":\"admin\",\"ownerType\":0,\"entriesInheriting\":true}" ).isEntriesInheriting() );
    // its own entries: the entries, then inheriting off
    RepositoryFileAclDto own = read( "{\"owner\":\"admin\",\"ownerType\":0,\"aces\":[{\"recipient\":\"suzy\",\"recipientType\":0,"
      + "\"modifiable\":true,\"permissions\":[0,1]}],\"entriesInheriting\":false}" );
    assertFalse( own.isEntriesInheriting() );
    assertEquals( 1, own.getAces().size() );
    assertEquals( "suzy", own.getAces().get( 0 ).getRecipient() );
  }

  @Test
  public void ownEntriesWithInheritingOffStayOff() throws Exception {
    RepositoryFileAclDto own = read( "{\"entriesInheriting\":false,\"aces\":[{\"recipient\":\"suzy\",\"recipientType\":0,"
      + "\"permissions\":[3]}],\"owner\":\"admin\"}" );
    assertFalse( own.isEntriesInheriting() );
    assertEquals( 1, own.getAces().size() );
  }

  @SuppressWarnings( { "unchecked", "rawtypes" } )
  private static RepositoryFileAclDto read( String json ) throws Exception {
    JacksonJaxbJsonProvider provider = new JacksonJaxbJsonProvider();
    return (RepositoryFileAclDto) provider.readFrom( (Class) RepositoryFileAclDto.class, RepositoryFileAclDto.class,
      new java.lang.annotation.Annotation[0], MediaType.APPLICATION_JSON_TYPE, null,
      new ByteArrayInputStream( json.getBytes( StandardCharsets.UTF_8 ) ) );
  }
}
