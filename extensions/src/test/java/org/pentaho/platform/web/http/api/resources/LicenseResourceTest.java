/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.api.resources;

import com.crosswalkdata.license.LicenseEnforcement;
import com.crosswalkdata.license.LicenseStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.core.Response;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import com.crosswalkdata.helix.license.HelixLicense;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** CWBA-574: {@code GET /api/license}, for administrators only. */
public class LicenseResourceTest {

  @Rule
  public TemporaryFolder temp = new TemporaryFolder();

  private String previousFile;
  private boolean admin;

  private final LicenseResource resource = new LicenseResource() {
    @Override
    protected boolean mayAdministerSecurity() {
      return admin;
    }
  };

  @Before
  public void noLicense() {
    previousFile = System.getProperty( LicenseStore.FILE_PROPERTY );
    System.setProperty( LicenseStore.FILE_PROPERTY, new File( temp.getRoot(), ".helix-license" ).getPath() );
  }

  @After
  public void restore() {
    if ( previousFile == null ) {
      System.clearProperty( LicenseStore.FILE_PROPERTY );
    } else {
      System.setProperty( LicenseStore.FILE_PROPERTY, previousFile );
    }
    LicenseEnforcement.setServerSafe( false );
  }

  @Test
  public void othersAreRefused() throws Exception {
    admin = false;
    Response response = resource.status();
    assertEquals( 403, response.getStatus() );
    assertTrue( String.valueOf( response.getEntity() ).contains( "Administer Security" ) );
  }

  @Test
  public void administratorsSeeTheStatus() throws Exception {
    admin = true;
    Response response = resource.status();
    assertEquals( 200, response.getStatus() );
    assertTrue( response.getHeaderString( "Cache-Control" ) == null
      || response.getHeaderString( "Cache-Control" ).contains( "no-store" ) );
    JsonNode json = new ObjectMapper().readTree( (String) response.getEntity() );
    assertEquals( "NOT_LICENSED", json.get( "state" ).asText() );
    assertEquals( "none", json.get( "source" ).asText() );
    assertTrue( json.get( "license" ).isNull() );
    assertTrue( json.get( "warnings" ).isArray() );
    assertTrue( json.has( "checkedAt" ) );
  }
}
