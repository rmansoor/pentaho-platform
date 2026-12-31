/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import org.junit.Test;

/**
 * CWBA-885: the web application's side of the Pipelines runtime loads and answers without the engine. kettle-engine is on
 * extensions' test class path only (its tests), so the proof is made by loading each class with a loader that hides
 * the engine's packages.
 */
public class EngineFreeTest {

  /** A loader that finds the web application's classes and no class of the engine layer (org.pentaho.di.* but the base). */
  private static final class HidingLoader extends ClassLoader {
    HidingLoader() {
      super( EngineFreeTest.class.getClassLoader() );
    }

    @Override
    protected Class<?> loadClass( String name, boolean resolve ) throws ClassNotFoundException {
      if ( name.startsWith( "org.pentaho.di.www." ) || name.startsWith( "org.pentaho.di.trans." )
        || name.startsWith( "org.pentaho.di.job." ) || name.equals( "org.pentaho.di.core.KettleEnvironment" ) ) {
        throw new ClassNotFoundException( name );
      }
      return super.loadClass( name, resolve );
    }
  }

  @Test
  public void thePluginsAbsenceIsAnsweredWithoutAnyEngineClass() throws Exception {
    ClassLoader hiding = new HidingLoader();
    for ( String name : new String[] { "com.crosswalkdata.platform.pipelines.PipelinesRuntime",
      "com.crosswalkdata.platform.pipelines.CarteProxyServlet", "com.crosswalkdata.platform.pipelines.ServerPipelineRunsResource",
      "com.crosswalkdata.platform.pipelines.FinishedServerRuns", "com.crosswalkdata.platform.pipelines.KettleBaseSystemListener",
      "com.crosswalkdata.platform.repository.PipelinesRepositorySync" } ) {
      try {
        Class.forName( name, true, hiding ).getDeclaredMethods();
      } catch ( LinkageError | ClassNotFoundException e ) {
        fail( name + " needs an engine class: " + e );
      }
    }
    assertNull( "no plugin, no runtime", PipelinesRuntime.get() );
  }
}
