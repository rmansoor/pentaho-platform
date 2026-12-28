/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import jakarta.ws.rs.WebApplicationException;
import org.junit.Test;
import org.pentaho.platform.api.engine.IContentGenerator;
import org.pentaho.platform.api.engine.PentahoAccessControlException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * [helix] CWBA-816: content whose data the user may not see (a cube none of whose roles they have) answers 403 with a
 * plain message, not the 500 page; other failures stay 500.
 */
public class GeneratorStreamingOutputRefusalTest {

  /** A content generator run that fails with {@code failure}. */
  private static GeneratorStreamingOutput failing( Exception failure ) {
    ContentGeneratorDescriptor desc = mock( ContentGeneratorDescriptor.class );
    when( desc.getContentGeneratorId() ).thenReturn( "reporting" );
    when( desc.getServicingFileType() ).thenReturn( "prpt" );
    return new GeneratorStreamingOutput( mock( IContentGenerator.class ), desc, null, null, List.of(), "generatedContent" ) {
      @Override
      protected void generateContent( OutputStream outputStream, GeneratorStreamingOutputProvider.MimeTypeCallback callback ) throws Exception {
        throw failure;
      }
    };
  }

  @Test
  public void aRefusalIsFoundAnywhereInTheCauses() {
    PentahoAccessControlException denied = new PentahoAccessControlException( "roles of this user don't correspond" );
    assertTrue( GeneratorStreamingOutput.refused( denied ) );
    assertTrue( GeneratorStreamingOutput.refused( new Exception( "Failed to map roles", new RuntimeException( denied ) ) ) );
    assertFalse( GeneratorStreamingOutput.refused( new Exception( "no connection", new IOException( "refused" ) ) ) );
    assertFalse( GeneratorStreamingOutput.refused( null ) );
  }

  @Test
  public void aRefusalAnswers403WithAPlainMessage() throws Exception {
    Exception failure = new Exception( "Failed to map roles",
      new PentahoAccessControlException( "MondrianOneToOneUserRoleListMapper.ERROR_001_ - roles [Finance, Board]" ) );
    WebApplicationException e = assertThrows( WebApplicationException.class,
      () -> failing( failure ).write( new ByteArrayOutputStream(), null ) );
    assertEquals( 403, e.getResponse().getStatus() );
    String body = (String) e.getResponse().getEntity();
    assertTrue( body, body.contains( "access to the data" ) );
    assertFalse( "names no roles or engine messages: " + body, body.contains( "Finance" ) || body.contains( "ERROR_001" ) );
  }

  @Test
  public void otherFailuresStay500() {
    IOException e = assertThrows( IOException.class,
      () -> failing( new IllegalStateException( "boom" ) ).write( new ByteArrayOutputStream(), null ) );
    assertTrue( e.getMessage().contains( "reporting" ) );
  }
}
