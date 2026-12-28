/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.lifecycle;

import org.apache.commons.logging.Log;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.repository2.unified.jcr.IPathConversionHelper;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;
import org.springframework.extensions.jcr.JcrTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CWBA-1043: the shipped upgrade step gives Business Analyst Create Content once, on a server made before it was a
 * shipped default, only while the role has exactly its shipped Publish Content; a grant is one audit line. The step is
 * set up from repository.spring.xml itself, so the shipped wiring is what is tested.
 */
public class BusinessAnalystCreateUpgradeTest {

  private static final File REPOSITORY_XML =
    new File( "../assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/repository.spring.xml" );
  private static final String CREATE = "org.pentaho.repository.create";
  private static final String PUBLISH = "org.pentaho.security.publish";

  private IRoleAuthorizationPolicyRoleBindingDao dao;
  private final List<String> markers = new ArrayList<>();
  private RolePermissionUpgradeRepositoryLifecycleManager step;
  private Log audit;
  private Log before;

  @Before
  public void setUp() throws Exception {
    dao = mock( IRoleAuthorizationPolicyRoleBindingDao.class );
    audit = mock( Log.class );
    before = RolePermissionUpgradeRepositoryLifecycleManager.auditLog;
    RolePermissionUpgradeRepositoryLifecycleManager.auditLog = audit;
    step = new RolePermissionUpgradeRepositoryLifecycleManager( dao, mock( TransactionTemplate.class ), mock( JcrTemplate.class ),
      mock( IPathConversionHelper.class ) ) {
      @Override public Boolean doesMetadataExists( String m ) {
        return markers.contains( m );
      }

      @Override public void addMetadataToRepository( String m ) {
        markers.add( m );
      }
    };
    // as repository.spring.xml sets it up
    assertTrue( REPOSITORY_XML.isFile() );
    NodeList beans = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse( REPOSITORY_XML ).getElementsByTagName( "bean" );
    Element bean = null;
    for ( int i = 0; i < beans.getLength(); i++ ) {
      if ( "businessAnalystCreateUpgrade".equals( ( (Element) beans.item( i ) ).getAttribute( "id" ) ) ) {
        bean = (Element) beans.item( i );
      }
    }
    assertTrue( "repository.spring.xml has businessAnalystCreateUpgrade", bean != null );
    NodeList props = bean.getElementsByTagName( "property" );
    for ( int i = 0; i < props.getLength(); i++ ) {
      Element p = (Element) props.item( i );
      switch ( p.getAttribute( "name" ) ) {
        case "marker": step.setMarker( p.getAttribute( "value" ) ); break;
        case "reason": step.setReason( p.getAttribute( "value" ) ); break;
        case "role": step.setRole( p.getAttribute( "value" ) ); break;
        case "permission": step.setPermission( p.getAttribute( "value" ) ); break;
        case "whenRoleHas":
          List<String> has = new ArrayList<>();
          NodeList vs = p.getElementsByTagName( "value" );
          for ( int k = 0; k < vs.getLength(); k++ ) {
            has.add( vs.item( k ).getTextContent().trim() );
          }
          step.setWhenRoleHas( has );
          break;
        default:
      }
    }
  }

  @After
  public void tearDown() {
    RolePermissionUpgradeRepositoryLifecycleManager.auditLog = before;
  }

  private void roleHas( String... perms ) {
    when( dao.getBoundLogicalRoleNames( any( ITenant.class ), eq( Arrays.asList( "Business Analyst" ) ) ) )
      .thenReturn( new ArrayList<>( Arrays.asList( perms ) ) );
  }

  @Test
  public void aRoleAsShippedGetsCreateContentOnceWithAnAuditLine() {
    roleHas( PUBLISH );
    step.startup();
    verify( dao ).setRoleBindings( any( ITenant.class ), eq( "Business Analyst" ), eq( Arrays.asList( PUBLISH, CREATE ) ) );
    verify( audit ).info( argThat( (Object m) -> String.valueOf( m ).contains( "\"Business Analyst\"" ) && String.valueOf( m ).contains( CREATE )
      && String.valueOf( m ).contains( "CWBA-1043" ) ) );
    assertEquals( Arrays.asList( "businessAnalystCreateAdded" ), markers );
    // the next start leaves it, also when an administrator has taken it away since
    roleHas( PUBLISH );
    step.startup();
    verify( dao ).setRoleBindings( any(), anyString(), anyList() );
  }

  @Test
  public void aRoleAnAdministratorChangedIsLeftAloneAndNotAudited() {
    roleHas( PUBLISH, "org.pentaho.scheduler.manage" );
    step.startup();
    verify( dao, never() ).setRoleBindings( any(), anyString(), anyList() );
    verify( audit, never() ).info( any() );
    assertEquals( Arrays.asList( "businessAnalystCreateAdded" ), markers );
  }

  @Test
  public void aNewServerAlreadyHasIt() {
    roleHas( PUBLISH, CREATE );
    step.startup();
    verify( dao, never() ).setRoleBindings( any(), anyString(), anyList() );
    verify( audit, never() ).info( any() );
  }

  @Test
  public void itRunsAfterReportAuthorsStep() throws Exception {
    String xml = new String( java.nio.file.Files.readAllBytes( REPOSITORY_XML.toPath() ), java.nio.charset.StandardCharsets.UTF_8 );
    int list = xml.indexOf( "id=\"backingRepositoryLifecycleManager\"" );
    assertTrue( xml.indexOf( "<ref bean=\"businessAnalystCreateUpgrade\"/>", list ) > xml.indexOf( "<ref bean=\"reportAuthorCreateUpgrade\"/>", list ) );
  }
}
