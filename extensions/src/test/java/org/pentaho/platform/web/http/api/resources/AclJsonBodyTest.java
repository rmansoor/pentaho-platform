/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import org.glassfish.jersey.jackson.internal.jackson.jaxrs.json.JacksonJaxbJsonProvider;
import org.junit.Test;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclAceDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclDto;
import org.pentaho.platform.repository2.unified.webservices.RepositoryFileAclAdapter;

import jakarta.ws.rs.core.MediaType;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;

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

  /**
   * CWBA-958: what a GET gives for a shared folder, with only "entriesInheriting" switched to true and sent back as is
   * (its entries still in it), is saved as inheriting.
   */
  @Test
  public void aSharedFolderSentBackWithInheritingOnIsSavedAsInheriting() throws Exception {
    RepositoryFileAcl shared = new RepositoryFileAcl.Builder( "f1", "admin", RepositoryFileSid.Type.USER )
      .entriesInheriting( false )
      .ace( new RepositoryFileSid( "suzy" ), EnumSet.of( RepositoryFilePermission.READ ) )
      .ace( new RepositoryFileSid( "Report Author", RepositoryFileSid.Type.ROLE ),
        EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) )
      .build();
    // as in the report's steps, permissions are sent back as integer arrays (a GET may give one as a plain value)
    String got = asArrays( write( new RepositoryFileAclAdapter().marshal( shared ) ) );
    assertTrue( got, got.contains( "\"entriesInheriting\":false" ) );

    RepositoryFileAcl saved = new RepositoryFileAclAdapter().unmarshal(
      read( got.replace( "\"entriesInheriting\":false", "\"entriesInheriting\":true" ) ) );
    assertTrue( "stored as inheriting", saved.isEntriesInheriting() );

    // and the other way round: what a GET gives for an inheriting folder, switched off with entries, stays off
    RepositoryFileAcl inheriting = new RepositoryFileAcl.Builder( "f1", "admin", RepositoryFileSid.Type.USER )
      .entriesInheriting( true ).build();
    String fresh = write( new RepositoryFileAclAdapter().marshal( inheriting ) );
    assertFalse( new RepositoryFileAclAdapter().unmarshal( read( fresh.replace( "\"entriesInheriting\":true",
      "\"entriesInheriting\":false" ) ) ).isEntriesInheriting() );
  }

  /** CWBA-1267: what a GET gives, with a single permission written as a plain value, is read back as it is. */
  @Test
  public void aGetAnswerCanBeSentBackAsItIs() throws Exception {
    RepositoryFileAcl shared = new RepositoryFileAcl.Builder( "f1", "admin", RepositoryFileSid.Type.USER )
      .entriesInheriting( false )
      .ace( new RepositoryFileSid( "suzy" ), EnumSet.of( RepositoryFilePermission.READ ) )
      .ace( new RepositoryFileSid( "Report Author", RepositoryFileSid.Type.ROLE ),
        EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ) )
      .build();
    String got = write( new RepositoryFileAclAdapter().marshal( shared ) );
    assertTrue( "the GET shape is unchanged: one permission is a plain value", got.contains( "\"permissions\":\"0\"" ) );

    RepositoryFileAcl back = new RepositoryFileAclAdapter().unmarshal( read( got ) );
    assertFalse( back.isEntriesInheriting() );
    assertEquals( 2, back.getAces().size() );
    assertEquals( EnumSet.of( RepositoryFilePermission.READ ), back.getAces().get( 0 ).getPermissions() );
    assertEquals( EnumSet.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE ),
      back.getAces().get( 1 ).getPermissions() );

    RepositoryFileAclAceDto one = read( "{\"aces\":[{\"recipient\":\"suzy\",\"recipientType\":0,\"permissions\":0}],"
      + "\"entriesInheriting\":false}" ).getAces().get( 0 );
    assertEquals( "a bare number too", java.util.Collections.singletonList( 0 ), one.getPermissions() );
  }

  private static String asArrays( String json ) {
    return json.replaceAll( "\"permissions\":\"?(\\d+)\"?(?=[,}])", "\"permissions\":[$1]" );
  }

  @SuppressWarnings( { "unchecked", "rawtypes" } )
  private static String write( RepositoryFileAclDto dto ) throws Exception {
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    new JacksonJaxbJsonProvider().writeTo( dto, (Class) RepositoryFileAclDto.class, RepositoryFileAclDto.class,
      new java.lang.annotation.Annotation[0], MediaType.APPLICATION_JSON_TYPE, null, out );
    return out.toString( StandardCharsets.UTF_8.name() );
  }

  @SuppressWarnings( { "unchecked", "rawtypes" } )
  private static RepositoryFileAclDto read( String json ) throws Exception {
    JacksonJaxbJsonProvider provider = new JacksonJaxbJsonProvider();
    return (RepositoryFileAclDto) provider.readFrom( (Class) RepositoryFileAclDto.class, RepositoryFileAclDto.class,
      new java.lang.annotation.Annotation[0], MediaType.APPLICATION_JSON_TYPE, null,
      new ByteArrayInputStream( json.getBytes( StandardCharsets.UTF_8 ) ) );
  }
}
