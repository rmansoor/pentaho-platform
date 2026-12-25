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



package org.pentaho.platform.plugin.action.jfreereport;

import org.pentaho.helix.engines.reporting.ParameterSet;
import org.pentaho.helix.engines.reporting.RenderRequest;
import org.pentaho.helix.engines.reporting.RenderResult;
import org.pentaho.helix.engines.reporting.ReportFormat;
import org.pentaho.helix.engines.reporting.ReportInfo;
import org.pentaho.helix.engines.reporting.ReportSource;
import org.pentaho.helix.engines.reporting.ReportingException;
import org.pentaho.helix.engines.reporting.ReportingService;
import org.pentaho.platform.plugin.services.importer.PlatformImportException;
import org.pentaho.platform.plugin.services.importer.PrptUnpackLimit;
import org.pentaho.reporting.engine.classic.core.ClassicEngineInfo;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;
import org.pentaho.reporting.engine.classic.core.parameters.ReportParameterDefinition;
import org.pentaho.reporting.libraries.base.util.StringUtils;
import org.pentaho.reporting.libraries.docbundle.DocumentMetaData;
import org.pentaho.reporting.libraries.docbundle.ODFMetaAttributeNames;
import org.pentaho.reporting.libraries.resourceloader.ResourceException;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The Reporting engine's {@link ReportingService} while the engine is still part of the server (CWBA-876). Code
 * outside the engine calls the interface; this class is the one place that turns the calls into engine calls. It lives
 * with the engine's other server classes ({@code plugin.action.jfreereport}) and moves with them into the Reporting
 * runtime plugin (CWBA-877), which replaces it.
 *
 * <p>Only {@link #describe(InputStream)} is implemented here, because it is the only call that code outside the engine
 * makes today (the report importer). Running a report stays with the existing components until CWBA-877: for now
 * {@link #formats()} is empty and {@link #render} and {@link #parameters} answer status 501.
 */
public class ClassicReportingService implements ReportingService {

  static final String NOT_YET = "Running reports through the Reporting service is not available yet";

  @Override
  public String engineVersion() {
    return ClassicEngineInfo.getInstance().getVersion();
  }

  @Override
  public Set<ReportFormat> formats() {
    return Collections.emptySet();
  }

  @Override
  public RenderResult render( RenderRequest request, OutputStream out ) throws ReportingException {
    throw new ReportingException( 501, NOT_YET );
  }

  @Override
  public ParameterSet parameters( ReportSource source, Map<String, Object> values, Locale locale )
    throws ReportingException {
    throw new ReportingException( 501, NOT_YET );
  }

  /**
   * Reads title, description, author, language and parameter names. The file is read into memory, so it is first
   * checked against the unpacked-size limits ({@link PrptUnpackLimit}, CWBA-528): a report over a limit is refused
   * with status 400.
   */
  @Override
  public ReportInfo describe( InputStream reportFile ) throws ReportingException {
    byte[] bytes;
    try {
      bytes = reportFile.readAllBytes();
    } catch ( IOException e ) {
      throw new ReportingException( 500, "The report file could not be read", e );
    }
    try {
      PrptUnpackLimit.check( bytes );
    } catch ( PlatformImportException e ) {
      throw new ReportingException( 400, e.getMessage(), e );
    }
    try {
      MasterReport report = (MasterReport) new ResourceManager().createDirectly( bytes, MasterReport.class ).getResource();
      DocumentMetaData meta = report.getBundle().getMetaData();
      return new ReportInfo( text( meta, ODFMetaAttributeNames.DublinCore.TITLE ),
        text( meta, ODFMetaAttributeNames.DublinCore.DESCRIPTION ), text( meta, ODFMetaAttributeNames.DublinCore.CREATOR ),
        text( meta, ODFMetaAttributeNames.DublinCore.LANGUAGE ), parameterNames( report ) );
    } catch ( ResourceException e ) {
      throw new ReportingException( 400, "An unexpected error occurred while parsing a report definition", e );
    }
  }

  /** A Dublin Core attribute as it was written, or null when it is missing; blank text is not changed here. */
  private static String text( DocumentMetaData meta, String name ) {
    Object value = meta.getBundleAttribute( ODFMetaAttributeNames.DublinCore.NAMESPACE, name );
    return value == null ? null : value.toString();
  }

  static List<String> parameterNames( MasterReport report ) {
    List<String> names = new ArrayList<>();
    ReportParameterDefinition definition = report.getParameterDefinition();
    if ( definition != null ) {
      for ( ParameterDefinitionEntry entry : definition.getParameterDefinitions() ) {
        if ( !StringUtils.isEmpty( entry.getName(), true ) ) {
          names.add( entry.getName() );
        }
      }
    }
    return names;
  }
}
