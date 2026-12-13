/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.web.http.filters;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.function.Function;

/**
 * Checks who a schedule runs as (CWBA-373) and where its output goes (CWBA-374) when it is created or
 * changed. Only an administrator may make a schedule run as another user (the ActionUser job
 * parameter), who must exist; without this, anyone who may schedule could run content as someone else.
 * And it refuses a schedule whose output goes to a folder its owner can't write to (CWBA-374), when it is
 * created or changed: {@code POST …/scheduler/job} and {@code …/job/update} of the scheduler plugin.
 * The plugin ships as a binary, so the check sits in front of it: the request's {@code outputFile}
 * (the output folder) must be a folder the signed-in user may write to; otherwise the answer is 400
 * (no such folder) or 403 (no write access), with the reason as plain text, and the plugin is not
 * called. Requests without an output folder, and anything that isn't a JSON POST, pass unchanged.
 * <p>
 * The same rule holds when a schedule runs: RepositoryFileStreamProvider refuses to write where the
 * owner may not, with a message the run's failure carries.
 */
public class ScheduleOutputFolderFilter implements Filter {

  private static final Log logger = LogFactory.getLog( ScheduleOutputFolderFilter.class );
  private static final ObjectMapper JSON = new ObjectMapper();
  /** A schedule request is small; anything larger isn't one, and passes to the plugin as it is. */
  static final int MAX_BODY = 1 << 20;

  /** What the filter needs to know about a folder, for the signed-in user. */
  public enum Folder { WRITABLE, READ_ONLY, MISSING }

  /** The job parameter naming who a schedule runs as (IScheduler.RESERVEDMAPKEY_ACTIONUSER). */
  static final String ACTION_USER = "ActionAdapterQuartzJob-ActionUser";
  static final String ADMINISTER_SECURITY = "org.pentaho.security.administerSecurity";

  /** What the filter asks the platform. */
  public interface Platform {
    /** A folder as `user` sees it; null: the signed-in user. */
    Folder folder( String path, String user );

    String currentUser();

    boolean isAdministrator();

    boolean userExists( String user );
  }

  private final Platform platform;

  public ScheduleOutputFolderFilter() {
    this( new PentahoPlatform() );
  }

  ScheduleOutputFolderFilter( Platform platform ) {
    this.platform = platform;
  }

  /** For tests that only check folders: the signed-in user, not an administrator. */
  ScheduleOutputFolderFilter( Function<String, Folder> folders ) {
    this( new Platform() {
      @Override
      public Folder folder( String path, String user ) {
        return folders.apply( path );
      }

      @Override
      public String currentUser() {
        return "suzy";
      }

      @Override
      public boolean isAdministrator() {
        return false;
      }

      @Override
      public boolean userExists( String user ) {
        return true;
      }
    } );
  }

  @Override
  public void init( FilterConfig config ) {
    // nothing to set up
  }

  @Override
  public void doFilter( ServletRequest request, ServletResponse response, FilterChain chain )
    throws IOException, ServletException {
    HttpServletRequest req = (HttpServletRequest) request;
    String type = req.getContentType();
    if ( !"POST".equals( req.getMethod() ) || type == null || !type.toLowerCase().contains( "json" ) ) {
      chain.doFilter( request, response );
      return;
    }
    byte[] body = req.getInputStream().readNBytes( MAX_BODY + 1 );
    HttpServletRequest replay = new BodyReplay( req, body );
    if ( body.length > MAX_BODY ) {
      chain.doFilter( replay, response );
      return;
    }
    HttpServletResponse res = (HttpServletResponse) response;
    String me = platform.currentUser();
    // CWBA-373: who the schedule runs as. Only an administrator may name someone else, who must exist.
    String owner = actionUser( body );
    boolean otherOwner = owner != null && !owner.equals( me );
    if ( otherOwner && !platform.isAdministrator() ) {
      logger.warn( "Schedule refused for " + me + ": asked to run it as " + owner + " without Administer Security" );
      refuse( res, HttpServletResponse.SC_FORBIDDEN, "Only an administrator can make a schedule run as another user." );
      return;
    }
    if ( otherOwner && !platform.userExists( owner ) ) {
      refuse( res, HttpServletResponse.SC_BAD_REQUEST, "There is no user " + owner + "." );
      return;
    }
    String folder = outputFolder( body );
    if ( folder != null ) {
      // the output is written as the schedule's owner: their write access is what counts
      Folder state = platform.folder( folder, otherOwner ? owner : null );
      if ( state != Folder.WRITABLE ) {
        logger.warn( "Schedule refused for " + me + ": output folder " + folder + " is " + state
          + ( otherOwner ? " for " + owner : "" ) );
        refuse( res, state == Folder.MISSING ? HttpServletResponse.SC_BAD_REQUEST : HttpServletResponse.SC_FORBIDDEN,
          state == Folder.MISSING
            ? "The output folder " + folder + " doesn't exist."
            : otherOwner
              ? owner + " can't save output in " + folder + ": they don't have permission to write there."
              : "You can't save output in " + folder + ": you don't have permission to write there." );
        return;
      }
    }
    if ( otherOwner ) {
      logger.info( "Audit: " + me + " scheduled \"" + jobName( body ) + "\" to run as " + owner );
    }
    chain.doFilter( replay, response );
  }

  private static void refuse( HttpServletResponse res, int status, String message ) throws IOException {
    res.setStatus( status );
    res.setContentType( "text/plain;charset=UTF-8" );
    res.getWriter().write( message );
  }

  /** The owner the request names (the ActionUser job parameter); null when it names none. */
  static String actionUser( byte[] body ) {
    try {
      for ( JsonNode p : JSON.readTree( body ).path( "jobParameters" ) ) {
        if ( ACTION_USER.equals( p.path( "name" ).asText() ) ) {
          JsonNode v = p.path( "stringValue" );
          String user = ( v.isArray() ? v.path( 0 ) : v ).asText( "" ).trim();
          return user.isEmpty() ? null : user;
        }
      }
    } catch ( IOException | RuntimeException e ) {
      // not JSON the filter understands
    }
    return null;
  }

  static String jobName( byte[] body ) {
    try {
      return JSON.readTree( body ).path( "jobName" ).asText( "" );
    } catch ( IOException | RuntimeException e ) {
      return "";
    }
  }

  /** The request's output folder ({@code outputFile}), without a trailing "/"; null when it names none. */
  static String outputFolder( byte[] body ) {
    try {
      JsonNode out = JSON.readTree( body ).path( "outputFile" );
      String folder = out.isTextual() ? out.asText().trim() : "";
      if ( folder.isEmpty() ) {
        return null;
      }
      // a full output path ("…/Name.*") names its folder
      if ( folder.endsWith( ".*" ) ) {
        folder = folder.substring( 0, Math.max( folder.lastIndexOf( '/' ), 0 ) );
      }
      while ( folder.length() > 1 && folder.endsWith( "/" ) ) {
        folder = folder.substring( 0, folder.length() - 1 );
      }
      return folder.isEmpty() ? "/" : folder;
    } catch ( IOException | RuntimeException e ) {
      // not JSON the filter understands: the plugin answers it
      return null;
    }
  }

  /** The platform as the filter asks it. */
  public static final class PentahoPlatform implements Platform {
    @Override
    public Folder folder( String path, String user ) {
      if ( user == null ) {
        return repositoryFolder( path );
      }
      try {
        return SecurityHelper.getInstance().runAsUser( user, () -> repositoryFolder( path ) );
      } catch ( Exception e ) {
        logger.warn( "Couldn't check " + path + " as " + user, e );
        return Folder.READ_ONLY;
      }
    }

    @Override
    public String currentUser() {
      return PentahoSessionHolder.getSession() != null ? PentahoSessionHolder.getSession().getName() : null;
    }

    @Override
    public boolean isAdministrator() {
      IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
      return policy != null && policy.isAllowed( ADMINISTER_SECURITY );
    }

    @Override
    public boolean userExists( String user ) {
      UserDetailsService users = PentahoSystem.get( UserDetailsService.class );
      if ( users == null ) {
        return true; // nothing to ask: the scheduler decides
      }
      try {
        return users.loadUserByUsername( user ) != null;
      } catch ( UsernameNotFoundException e ) {
        return false;
      }
    }
  }

  static Folder repositoryFolder( String path ) {
    IUnifiedRepository repository = PentahoSystem.get( IUnifiedRepository.class );
    if ( repository == null ) {
      return Folder.WRITABLE; // nothing to check against: the plugin and the run decide
    }
    RepositoryFile file = repository.getFile( path );
    if ( file == null || !file.isFolder() ) {
      return Folder.MISSING;
    }
    return repository.hasAccess( path, EnumSet.of( RepositoryFilePermission.WRITE ) ) ? Folder.WRITABLE : Folder.READ_ONLY;
  }

  @Override
  public void destroy() {
    // nothing to release
  }

  /** The request with the body this filter read, for the plugin to read again. */
  static final class BodyReplay extends HttpServletRequestWrapper {
    private final byte[] body;

    BodyReplay( HttpServletRequest request, byte[] body ) {
      super( request );
      this.body = body;
    }

    @Override
    public ServletInputStream getInputStream() {
      ByteArrayInputStream in = new ByteArrayInputStream( body );
      return new ServletInputStream() {
        @Override
        public boolean isFinished() {
          return in.available() == 0;
        }

        @Override
        public boolean isReady() {
          return true;
        }

        @Override
        public void setReadListener( ReadListener listener ) {
          throw new UnsupportedOperationException();
        }

        @Override
        public int read() {
          return in.read();
        }

        @Override
        public int read( byte[] b, int off, int len ) {
          return in.read( b, off, len );
        }
      };
    }

    @Override
    public BufferedReader getReader() {
      String encoding = getCharacterEncoding();
      return new BufferedReader( new InputStreamReader( getInputStream(),
        encoding != null ? java.nio.charset.Charset.forName( encoding ) : StandardCharsets.UTF_8 ) );
    }

    @Override
    public int getContentLength() {
      return body.length;
    }

    @Override
    public long getContentLengthLong() {
      return body.length;
    }
  }
}
