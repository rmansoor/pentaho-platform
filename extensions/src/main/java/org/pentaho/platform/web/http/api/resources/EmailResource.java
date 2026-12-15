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



package org.pentaho.platform.web.http.api.resources;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.email.IEmailConfiguration;
import org.pentaho.platform.api.email.IEmailService;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.services.email.EmailConfiguration;
import org.pentaho.platform.plugin.services.email.EmailService;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.pentaho.platform.security.policy.rolebased.actions.RepositoryCreateAction;
import org.pentaho.platform.security.policy.rolebased.actions.RepositoryReadAction;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import static jakarta.ws.rs.core.Response.Status.UNAUTHORIZED;

/**
 * Configures and manage the Email configuration in the platform
 * @author rmansoor
 *
 */

@org.codehaus.enunciate.XmlTransient
@Path( "/emailconfig/" )
public class EmailResource extends AbstractJaxRSResource {
  /**
   * The logger for this class
   */
  private static final Log logger = LogFactory.getLog( EmailResource.class );

  private IEmailService emailService = null;
  private IAuthorizationPolicy policy;

  /**
   * Constructs an instance of this class using the default email service
   * 
   * @throws IllegalArgumentException
   *           Indicates that the default location for the email configuration file is invalid
   */
  public EmailResource() throws IllegalArgumentException {

    emailService = PentahoSystem.get( IEmailService.class, "IEmailService", PentahoSessionHolder.getSession() );

    if ( emailService == null ) {
      emailService = new EmailService();
    }
    init( emailService );
  }

  /**
   * Constructs an instance of this class using the default email service
   * 
   * @throws IllegalArgumentException
   *           Indicates that the default location for the email configuration file is invalid
   */
  public EmailResource( final IEmailService emailService ) throws IllegalArgumentException {
    init( emailService );
  }

  private void init( final IEmailService emailService ) {
    if ( emailService == null ) {
      throw new IllegalArgumentException();
    }
    this.emailService = emailService;
    try {
      policy = PentahoSystem.get( IAuthorizationPolicy.class );
    } catch ( Exception ex ) {
      logger.warn( "Unable to get IAuthorizationPolicy: " + ex.getMessage() );
    }
  }

  /**
   * Delete the stored email configuration from the platform.
   * @param emailConfiguration <code> EmailConfiguration </code> 
   * @return
   */
  @GET
  @Path( "/resetEmailConfig" )
  @Produces( { MediaType.TEXT_PLAIN, MediaType.APPLICATION_JSON } )
  public Response deleteEmailConfig() {
    if ( canAdminister() ) {
      try {
        emailService.setEmailConfig( new EmailConfiguration() );
        return Response.ok().build();
      } catch ( Exception e ) {
        return Response.serverError().build();
      }
    } else {
      return Response.status( UNAUTHORIZED ).build();
    }
  }

  /**
   * Stores the email configuration in the platform
   * @param emailConfiguration <code> EmailConfiguration </code>
   * @return
   */
  @PUT
  @Path( "/setEmailConfig" )
  @Consumes( { MediaType.APPLICATION_JSON } )
  @Produces( { MediaType.TEXT_PLAIN, MediaType.APPLICATION_JSON } )
  public Response setEmailConfig( EmailConfiguration emailConfiguration ) {
    if ( canAdminister() ) {
      try {
        emailService.setEmailConfig( withSavedSecrets( emailConfiguration ) );
        return Response.ok().build();
      } catch ( Exception e ) {
        return Response.serverError().build();
      }
    } else {
      return Response.status( UNAUTHORIZED ).build();
    }

  }

  /**
   * Retrieves the email configuration
   * @return emailConfiguration <code> EmailConfiguration </code>
   */
  @GET
  @Path( "/getEmailConfig" )
  @Produces( { MediaType.APPLICATION_JSON } )
  public IEmailConfiguration getEmailConfig() {
    if ( canAdminister() ) {
      try {
        return masked( emailService.getEmailConfig() );
      } catch ( Exception e ) {
        return new EmailConfiguration();
      }
    } else {
      return new EmailConfiguration();
    }
  }

  /**
   * Process the current email configuration
   * @param emailConfiguration <code> EmailConfiguration </code>
   * @return
   * @throws Exception
   */
  @PUT
  @Path( "/sendEmailTest" )
  @Consumes( { MediaType.APPLICATION_JSON } )
  @Produces( { MediaType.TEXT_PLAIN, MediaType.APPLICATION_JSON } )
  public Response sendEmailTest( EmailConfiguration emailConfiguration ) throws Exception {
    if ( canAdminister() ) {
      return Response.ok( emailService.sendEmailTest( withSavedSecrets( emailConfiguration ) ) ).build();
    } else {
      return Response.status( UNAUTHORIZED ).build();
    }
  }
  /**
   * Checks whether the current email configuration is valid
   * @return ("true" or "false")
   */
  @GET
  @Path( "/isValid" )
  @Produces( { MediaType.TEXT_PLAIN } )
  public Response isValid() {
    try {
      if ( emailService.isValid() ) {
        return Response.ok( "true" ).build();
      }
    } catch ( Exception e ) {
      //ignore
    }
    return Response.ok( "false" ).build();
  }

  /**
   * Check if user has the rights to administrator
   * 
   */
  /**
   * What getEmailConfig sends in place of a saved password, client secret, refresh token or authorization code: secrets
   * are write-only (CWBA-38). Sent back unchanged (on save or test), it keeps the saved value; an empty value clears it.
   */
  public static final String SAVED_SECRET = "********";

  private static String mask( final String secret ) {
    return secret == null || secret.isEmpty() ? secret : SAVED_SECRET;
  }

  private static String keep( final String incoming, final String saved ) {
    return SAVED_SECRET.equals( incoming ) ? saved : incoming;
  }

  /** The configuration with its secrets replaced by {@link #SAVED_SECRET}. Works on the copy the service returns. */
  static IEmailConfiguration masked( final IEmailConfiguration config ) {
    if ( config != null ) {
      config.setPassword( mask( config.getPassword() ) );
      config.setClientSecret( mask( config.getClientSecret() ) );
      config.setRefreshToken( mask( config.getRefreshToken() ) );
      config.setAuthorizationCode( mask( config.getAuthorizationCode() ) );
    }
    return config;
  }

  /** Puts the saved secrets back where the request carries {@link #SAVED_SECRET}. */
  private <T extends IEmailConfiguration> T withSavedSecrets( final T config ) {
    if ( config == null
      || !( SAVED_SECRET.equals( config.getPassword() ) || SAVED_SECRET.equals( config.getClientSecret() )
        || SAVED_SECRET.equals( config.getRefreshToken() ) || SAVED_SECRET.equals( config.getAuthorizationCode() ) ) ) {
      return config;
    }
    final IEmailConfiguration saved = emailService.getEmailConfig();
    config.setPassword( keep( config.getPassword(), saved == null ? null : saved.getPassword() ) );
    config.setClientSecret( keep( config.getClientSecret(), saved == null ? null : saved.getClientSecret() ) );
    config.setRefreshToken( keep( config.getRefreshToken(), saved == null ? null : saved.getRefreshToken() ) );
    config.setAuthorizationCode( keep( config.getAuthorizationCode(), saved == null ? null : saved.getAuthorizationCode() ) );
    return config;
  }

  private boolean canAdminister() {
    return policy.isAllowed( RepositoryReadAction.NAME ) && policy.isAllowed( RepositoryCreateAction.NAME )
        && ( policy.isAllowed( AdministerSecurityAction.NAME ) );

  }
}
