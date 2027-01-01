/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr.access;

import com.crosswalkdata.platform.api.permissions.IPluginAccess;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** CWBA-1375: the temporary allow-all plugin access allows everything and says once that nothing is enforced. */
public class AllowAllPluginAccessTest {

  private final AllowAllPluginAccess access = new AllowAllPluginAccess();

  @Test
  public void nothingIsMissingToRunAnyFileForAnyUser() {
    assertEquals( Optional.empty(), access.missingToRun( "admin", "/public/a.prpt" ) );
    assertEquals( Optional.empty(), access.missingToRun( "someone-without-roles", "/home/x/report.xaction" ) );
    assertEquals( Optional.empty(), access.missingToRun( null, null ) );
  }

  @Test
  public void theGateThatMustNotGuessAlsoAllows() {
    assertEquals( Optional.empty(), access.missingToRunOrFail( "admin", "/public/a.prpt" ) );
  }

  @Test
  public void noFileTypeIsGuardedOrHiddenAndNothingIsMissingForTheCurrentUser() {
    assertTrue( access.guardedTypes().isEmpty() );
    assertTrue( access.hiddenTypesForCurrentUser().isEmpty() );
    for ( String action : new String[] { "view", "run", "edit" } ) {
      assertEquals( Optional.empty(), access.missingForCurrentUser( "/public/a.prpt", action ) );
    }
  }

  @Test
  public void startUpLogsOneWarnLineThatSaysPermissionsAreNotEnforced() {
    List<LogEvent> events = new ArrayList<>();
    LoggerContext ctx = (LoggerContext) LogManager.getContext( false );
    String name = AllowAllPluginAccess.class.getName();
    LoggerConfig lc = ctx.getConfiguration().getLoggerConfig( name );
    Level level = lc.getLevel();
    AbstractAppender appender = new AbstractAppender( "CWBA-1375-capture", null, null, true, Property.EMPTY_ARRAY ) {
      @Override
      public void append( LogEvent event ) {
        if ( name.equals( event.getLoggerName() ) ) {
          events.add( event.toImmutable() );
        }
      }
    };
    appender.start();
    lc.addAppender( appender, Level.TRACE, null );
    lc.setLevel( Level.TRACE );
    ctx.updateLoggers();
    try {
      access.logNotEnforced();
    } finally {
      lc.removeAppender( appender.getName() );
      lc.setLevel( level );
      ctx.updateLoggers();
      appender.stop();
    }
    assertEquals( events.toString(), 1, events.size() );
    assertEquals( Level.WARN, events.get( 0 ).getLevel() );
    String text = events.get( 0 ).getMessage().getFormattedMessage();
    assertTrue( text, text.startsWith( "Plugin permissions are not enforced on this server (allow-all plugin access" ) );
  }

  @Test
  public void itIsAnIPluginAccess() {
    IPluginAccess asInterface = access;
    assertEquals( Optional.empty(), asInterface.missingToRun( "u", "/f.prpt" ) );
  }
}
