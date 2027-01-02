/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.util;

import org.pentaho.platform.api.engine.IEngines;
import com.crosswalkdata.platform.access.PlatformAccess;
import org.pentaho.platform.api.engine.IPluginManager;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The optional engines (engine-plugins design, rule 8; CWBA-1032): Reporting, Pipelines and Analysis, which plugins
 * bring, and the file types that need each. Core keeps this list because a missing plugin registers nothing: without
 * it, a {@code .prpt} file on a server without Reporting would look like a file nobody knows, not one that needs the
 * Reporting plugin. The console, the scheduler and the server's answers all decide from here.
 * <p>
 * An engine's <em>runtime</em> runs, views, schedules and exports its content; its <em>designer</em> creates and edits
 * it, and never counts as installed without the runtime.
 */
public final class Engines {

  /** One engine: its id, the plugins that bring its runtime and its designer, and its file types. */
  public enum Engine {
    REPORTING( "reporting", List.of( "reporting" ), List.of( "studio-reporting" ), List.of( "prpt", "prpti", "xtable" ) ),
    // CWBA-885: "pipelines" is the runtime plugin (system/pipelines, the Kettle engine); pdi-platform-plugin requires it
    PIPELINES( "pipelines", List.of( "pipelines", "pdi-platform-plugin" ), List.of( "studio-pipelines" ), List.of( "ktr", "kjb" ) ),
    ANALYSIS( "analysis", List.of( "analytics-studio" ), List.of( "analytics-studio" ), List.of( "xview", "xanalyzer" ) );

    private final String id;
    private final List<String> runtimePlugins;
    private final List<String> designerPlugins;
    private final List<String> fileTypes;

    Engine( String id, List<String> runtimePlugins, List<String> designerPlugins, List<String> fileTypes ) {
      this.id = id;
      this.runtimePlugins = runtimePlugins;
      this.designerPlugins = designerPlugins;
      this.fileTypes = fileTypes;
    }

    public String id() {
      return id;
    }

    /** Extensions, lower case, without the dot. */
    public List<String> fileTypes() {
      return fileTypes;
    }

    public List<String> runtimePlugins() {
      return runtimePlugins;
    }

    public List<String> designerPlugins() {
      return designerPlugins;
    }
  }

  /** What is installed of one engine. */
  public static final class State {
    private final Engine engine;
    private final boolean runtime;
    private final boolean designer;

    State( Engine engine, boolean runtime, boolean designer ) {
      this.engine = engine;
      this.runtime = runtime;
      this.designer = runtime && designer;
    }

    public Engine engine() {
      return engine;
    }

    public boolean runtime() {
      return runtime;
    }

    public boolean designer() {
      return designer;
    }
  }

  private Engines() {
  }

  /** The engine a file type belongs to ("prpt" or ".PRPT" or "/public/a.prpt"), or null for one no engine needs. */
  public static Engine forFile( String nameOrType ) {
    if ( nameOrType == null ) {
      return null;
    }
    String type = nameOrType;
    int slash = Math.max( type.lastIndexOf( '/' ), type.lastIndexOf( ':' ) );
    if ( slash >= 0 ) {
      type = type.substring( slash + 1 );
    }
    int dot = type.lastIndexOf( '.' );
    if ( dot >= 0 ) {
      type = type.substring( dot + 1 );
    }
    type = type.toLowerCase( Locale.ROOT );
    for ( Engine e : Engine.values() ) {
      if ( e.fileTypes.contains( type ) ) {
        return e;
      }
    }
    return null;
  }

  /** The engine with this id ("reporting"), or null. */
  public static Engine byId( String id ) {
    for ( Engine e : Engine.values() ) {
      if ( e.id.equals( id ) ) {
        return e;
      }
    }
    return null;
  }

  /** Each engine's state, from the ids of the plugins the server loaded. */
  public static List<State> states( Collection<String> registeredPlugins ) {
    Set<String> loaded = registeredPlugins == null ? Collections.emptySet() : new HashSet<>( registeredPlugins );
    java.util.ArrayList<State> out = new java.util.ArrayList<>();
    for ( Engine e : Engine.values() ) {
      out.add( new State( e, loaded.stream().anyMatch( e.runtimePlugins::contains ),
        loaded.stream().anyMatch( e.designerPlugins::contains ) ) );
    }
    return out;
  }

  /** Each engine's state on this server; every engine missing when there is no plugin manager. */
  public static List<State> states() {
    IPluginManager manager = PlatformAccess.get( IPluginManager.class );
    List<String> registered = null;
    try {
      registered = manager == null ? null : manager.getRegisteredPlugins();
    } catch ( RuntimeException e ) {
      // no plugin manager yet: nothing is installed
    }
    return states( registered );
  }

  /** Whether this engine's runtime is installed on this server. */
  public static boolean installed( Engine engine ) {
    for ( State s : states() ) {
      if ( s.engine == engine ) {
        return s.runtime;
      }
    }
    return false;
  }

  /** {@link IEngines} for the platform's lookups, by engine id; registered in pentahoObjects.spring.xml. */
  public static final class Provider implements IEngines {
    @Override
    public String forFile( String nameOrType ) {
      Engine e = Engines.forFile( nameOrType );
      return e == null ? null : e.id();
    }

    @Override
    public boolean known( String id ) {
      return Engines.byId( id ) != null;
    }

    @Override
    public boolean installed( String id ) {
      Engine e = Engines.byId( id );
      return e != null && Engines.installed( e );
    }
  }
}
