/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU Lesser General Public License, version 2.1 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU Lesser General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/old-licenses/lgpl-2.1.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU Lesser General Public License for more details.
 *
 *
 * Copyright (c) 2002-2018 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.web.servlet;

import org.apache.commons.io.IOUtils;
import org.apache.commons.lang.StringUtils;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.engine.PluginBeanException;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.util.UUIDUtil;
import org.pentaho.platform.web.servlet.messages.Messages;
import org.safehaus.uuid.UUID;
import org.owasp.encoder.Encode;

import jakarta.servlet.Servlet;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collection;

// Activates multipart processing for Request#getParts. The container applies fixed upper bounds (a safety ceiling that
// protects the server); the limit that applies to a given upload is the plugin's, which is read at run time and checked
// in getUploadPart. The threshold is the 10 KB in-memory limit that was used before; the temp location is the
// container's default.
@MultipartConfig( fileSizeThreshold = 10240, maxFileSize = 1073741824L, maxRequestSize = 1090519040L )
public class PluggableUploadFileServlet extends HttpServlet implements Servlet {

  private static final long serialVersionUID = -1575521113175397124L;

  /** Field name reported when the container rejects a request before any part could be read. */
  private static final String UNKNOWN_FIELD_NAME = "file";

  protected void doPost( HttpServletRequest request, HttpServletResponse response ) throws ServletException,
    IOException {
    Part uploadItem = null;
    try {

      IUploadFileServletPlugin uploaderPlugin = getUploaderBean( getDispatchKey( request ), response );
      if ( uploaderPlugin == null ) {
        return;
      }

      response.setContentType( "text/plain" ); //$NON-NLS-1$
      uploadItem = getUploadPart( request, uploaderPlugin.getMaxFileSize() );
      if ( uploadItem == null ) {
        response.getWriter().write(
            Messages.getInstance().getErrorString( "PluggableUploadFileServlet.ERROR_0001_NO_FILE_TO_UPLOAD" ) ); //$NON-NLS-1$
        return;
      }

      String path = PentahoSystem.getApplicationContext().getSolutionPath( uploaderPlugin.getTargetFolder() );

      File pathDir = new File( path );
      // create the path if it doesn't exist yet
      if ( !pathDir.exists() ) {
        pathDir.mkdirs();
      }

      if ( uploadItem.getSize() + getFolderSize( pathDir ) > uploaderPlugin.getMaxFolderSize() ) {
        response.getWriter().write(
            Messages.getInstance().getErrorString( "PluggableUploadFileServlet.ERROR_0004_FOLDER_SIZE_LIMIT_REACHED" ) ); //$NON-NLS-1$
        return;
      }

      UUID id = UUIDUtil.getUUID();
      String filename = id.toString() + uploaderPlugin.getFileExtension();

      File outFile = new File( path, filename );

      if ( doesFileExists( outFile ) ) {
        response.getWriter().write(
            Messages.getInstance().getErrorString( "PluggableUploadFileServlet.ERROR_0002_FILE_ALREADY_EXIST" ) ); //$NON-NLS-1$
        return;
      }

      InputStream fileInputStream = uploadItem.getInputStream();
      FileOutputStream outputStream = new FileOutputStream( outFile );
      try {
        IOUtils.copy( fileInputStream, outputStream );
      } finally {
        if ( outputStream != null ) {
          outputStream.close();
        }
        if ( fileInputStream != null ) {
          fileInputStream.close();
        }
      }

      uploaderPlugin.onSuccess( outFile.getAbsolutePath(), response );
    } catch ( Exception e ) {
      response.getWriter().write(
          Messages.getInstance().getErrorString(
              "PluggableUploadFileServlet.ERROR_0005_UNKNOWN_ERROR", e.getLocalizedMessage() ) ); //$NON-NLS-1$
    } finally {
      deleteQuietly( uploadItem );
    }
  }

  protected IUploadFileServletPlugin getUploaderBean( String uploaderBeanId, HttpServletResponse response )
    throws PluginBeanException, IOException {
    if ( StringUtils.isEmpty( uploaderBeanId ) ) {
      response.getWriter().write(
          Messages.getInstance().getErrorString( "PluggableUploadFileServlet.ERROR_0006_NO_UPLOADER_FOUND" ) ); //$NON-NLS-1$
      return null;
    }

    IPluginManager pluginManager = PentahoSystem.get( IPluginManager.class );

    if ( !pluginManager.isBeanRegistered( uploaderBeanId ) ) {
      response.getWriter().write(
          Messages.getInstance().getErrorString(
            "PluggableUploadFileServlet.ERROR_0008_NO_UPLOADER_BY_ID", Encode.forHtml( uploaderBeanId ) ) ); //$NON-NLS-1$
      return null;
    }

    Object uploaderBean = pluginManager.getBean( uploaderBeanId );
    if ( !( uploaderBean instanceof IUploadFileServletPlugin ) ) {
      response.getWriter().write(
          Messages.getInstance().getErrorString(
              "PluggableUploadFileServlet.ERROR_0007_UPLOADER_WRONG_TYPE", IUploadFileServletPlugin.class.getName() ) ); //$NON-NLS-1$
      return null;
    }

    IUploadFileServletPlugin uploaderPlugin = (IUploadFileServletPlugin) uploaderBean;
    return uploaderPlugin;
  }

  /**
   * Returns the first part that is a file (not a form field), or null if there is none. Every part is checked against
   * the plugin's maximum size, which is only known at run time, so it cannot be set on the multipart configuration.
   */
  private Part getUploadPart( HttpServletRequest request, long maxFileSize ) throws IOException, ServletException {
    Collection<Part> parts;
    try {
      parts = request.getParts();
    } catch ( IllegalStateException e ) {
      // the container rejected the request because it exceeds the configured maximum
      throw new IOException( sizeMessage( UNKNOWN_FIELD_NAME, maxFileSize ), e );
    }
    Part found = null;
    try {
      for ( Part part : parts ) {
        if ( part.getSize() > maxFileSize ) {
          throw new IOException( sizeMessage( part.getName(), maxFileSize ) );
        }
        if ( found == null && part.getSubmittedFileName() != null ) {
          found = part;
        }
      }
    } catch ( IOException e ) {
      for ( Part part : parts ) {
        deleteQuietly( part );
      }
      throw e;
    }
    return found;
  }

  private static String sizeMessage( String fieldName, long maxFileSize ) {
    return "The field " + fieldName + " exceeds its maximum permitted size of " + maxFileSize + " bytes.";
  }

  private static void deleteQuietly( Part part ) {
    if ( part != null ) {
      try {
        part.delete();
      } catch ( IOException e ) {
        // the container removes what is left of its temp files
      }
    }
  }

  private long getFolderSize( File folder ) {
    long foldersize = 0;
    File[] filelist = folder.listFiles();
    for ( int i = 0; i < filelist.length; i++ ) {
      if ( filelist[i].isDirectory() ) {
        foldersize += getFolderSize( filelist[i] );
      } else {
        foldersize += filelist[i].length();
      }
    }
    return foldersize;
  }

  private boolean doesFileExists( File file ) {
    return file.exists();
  }

  /**
   * Returns the dispatch key for this request. This name is the part of the request path beyond the servlet base path.
   * I.e. if the PluggableUploadFileServlet is mapped to the "/upload" context in web.xml, then this method will return
   * "testuploader" given a request to "http://localhost:8080/pentaho/upload/testuploader".
   * 
   * @return the part of the request url used to dispatch the request
   */
  public String getDispatchKey( HttpServletRequest request ) {
    // path info will give us what we want with
    String requestPathInfo = request.getPathInfo();
    if ( requestPathInfo.startsWith( "/" ) ) { //$NON-NLS-1$
      requestPathInfo = requestPathInfo.substring( 1 );
    }
    return requestPathInfo;
  }
}
