/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package com.crosswalkdata.platform.api.permissions;

import java.util.Optional;
import java.util.Set;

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

  /** CWBA-1155: the file types a plugin guards (lower case, no dot), for anyone: a cheap way to skip the checks. */
  default Set<String> guardedTypes() {
    return Set.of();
  }

  /**
   * CWBA-1155: the file types (lower case, no dot) the signed-in user may not view, because a plugin guards them with a
   * permission the user lacks. Listings leave their files out.
   */
  default Set<String> hiddenTypesForCurrentUser() {
    return Set.of();
  }

  /**
   * CWBA-1155: the permission the signed-in user lacks to {@code action} ({@code view}, {@code run} or {@code edit})
   * a file of this name or path, by its type; empty when they hold it or nothing guards the type.
   */
  default Optional<Missing> missingForCurrentUser( String filePath, String action ) {
    return Optional.empty();
  }
}
