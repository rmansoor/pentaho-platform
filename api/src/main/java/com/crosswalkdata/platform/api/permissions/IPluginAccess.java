/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package com.crosswalkdata.platform.api.permissions;

import java.util.Optional;

/**
 * What plugin permissions allow (CWBA-1130), for code outside the server's web layer: the scheduler asks it whether the
 * owner of a schedule may still run the schedule's file. The server's implementation reads the guards of the installed
 * plugins' manifests; a file type no loaded plugin guards needs nothing.
 */
public interface IPluginAccess {

  /** A permission a user lacks: its id, its English name, and the plugin that declares it. */
  record Missing( String permission, String name, String plugin ) {
  }

  /**
   * The permission {@code userName} lacks to run {@code filePath} (by its file type), or empty when they hold every
   * permission the type needs for running, nothing guards it, or their roles can't be read now (nothing is decided on a
   * guess). Works for a user who isn't signed in.
   */
  Optional<Missing> missingToRun( String userName, String filePath );

  /**
   * Like {@link #missingToRun}, but when the user's roles can't be read now it throws {@link CannotCheck} instead of
   * answering empty. For a gate that must not let anything through on a guess, such as the check before a scheduled
   * run, which passes through no web filter.
   */
  default Optional<Missing> missingToRunOrFail( String userName, String filePath ) {
    return missingToRun( userName, filePath );
  }

  /** The permissions of a user can't be checked now; ask again later. */
  class CannotCheck extends RuntimeException {
    public CannotCheck( String message ) {
      super( message );
    }
  }
}
