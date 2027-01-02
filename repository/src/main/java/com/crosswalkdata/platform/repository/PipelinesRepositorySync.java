/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.repository;

import com.pentaho.pdi.ws.IRepositorySyncWebService;
import com.pentaho.pdi.ws.RepositorySyncException;
import com.pentaho.pdi.ws.RepositorySyncStatus;
import jakarta.jws.WebService;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.util.function.Supplier;

/**
 * The repository sync web service, {@code /webservices/repositorySync} (Spoon registers this server's repository with
 * it). Its work needs the Kettle engine, which is in the Pipelines runtime plugin (CWBA-885): the plugin publishes its
 * {@code RepositorySyncWebService} as an {@link IRepositorySyncWebService}, and this endpoint in the web application
 * passes each call on. Without the plugin a sync is refused with "needs the Pipelines plugin".
 */
@WebService( endpointInterface = "com.pentaho.pdi.ws.IRepositorySyncWebService", serviceName = "repositorySync",
  portName = "repositorySyncPort", targetNamespace = "http://www.pentaho.org/ws/1.0" )
public class PipelinesRepositorySync implements IRepositorySyncWebService {

  static final String NOT_INSTALLED = "This needs the Pipelines plugin";

  private final Supplier<IRepositorySyncWebService> engine;

  public PipelinesRepositorySync() {
    this( PipelinesRepositorySync::published );
  }

  PipelinesRepositorySync( Supplier<IRepositorySyncWebService> engine ) {
    this.engine = engine;
  }

  /** The plugin's service, or null; never this endpoint itself. */
  private static IRepositorySyncWebService published() {
    try {
      IRepositorySyncWebService service = PentahoSystem.get( IRepositorySyncWebService.class );
      return service instanceof PipelinesRepositorySync ? null : service;
    } catch ( RuntimeException e ) {
      return null;
    }
  }

  @Override
  public RepositorySyncStatus sync( String repositoryId, String repositoryUrl ) throws RepositorySyncException {
    IRepositorySyncWebService service = engine.get();
    if ( service == null ) {
      throw new RepositorySyncException( NOT_INSTALLED );
    }
    return service.sync( repositoryId, repositoryUrl );
  }

  @Override
  public void logout() {
    IRepositorySyncWebService service = engine.get();
    if ( service != null ) {
      service.logout();
    }
  }
}
