/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package mondrian.server;

import mondrian.olap.MondrianServer;

import java.lang.reflect.Field;

/**
 * CWBA-1076: lets the platform make a Mondrian server forget its view of the catalogs it serves.
 *
 * <p>A {@link FileRepository} keeps the catalogs its content finder listed, and forgets them only every
 * {@code XmlaSchemaRefreshInterval} of the Mondrian properties (3 seconds by default). A catalog published in between
 * is unknown to it, so a connection to it fails with "Unknown catalog". {@link FileRepository#clearServerInfo()}, which
 * that timer calls, is protected: this class is in Mondrian's package to call it. The next connection reads the
 * content again.
 *
 * <p>Why a class in Mondrian's package: the platform can't reach the server's view any other way, and calling the same
 * method as Mondrian's own timer changes nothing Mondrian doesn't already do every few seconds. A Mondrian upgrade must
 * keep {@code FileRepository.clearServerInfo()}; if it is removed or renamed, this class stops compiling. If our
 * patched Mondrian is rebuilt, a public method there would be the cleaner way, and this class can go.
 *
 * <p>helix-10.1: Mondrian 10.1 has no {@code MondrianServer.getRepository()}; the server's repository is the private
 * field {@code repository} of {@link MondrianServerImpl}, read here. If an upgrade renames it, {@link #forget} answers
 * false (the list then waits for Mondrian's timer, as before CWBA-1076) and RepositoryViewsTest fails.
 */
public final class RepositoryViews {

  private RepositoryViews() {
  }

  /**
   * Makes {@code server} read its catalogs again on the next connection.
   *
   * @return false when the server keeps no such view (another kind of repository), or there is no server
   */
  public static boolean forget( MondrianServer server ) {
    if ( server == null ) {
      return false;
    }
    Repository repository = repositoryOf( server );
    if ( repository instanceof FileRepository ) {
      ( (FileRepository) repository ).clearServerInfo();
      return true;
    }
    return false;
  }

  /** The repository a Mondrian 10.1 server serves its catalogs from; null when it can't be read. */
  static Repository repositoryOf( MondrianServer server ) {
    if ( !( server instanceof MondrianServerImpl ) ) {
      return null;
    }
    try {
      Field field = MondrianServerImpl.class.getDeclaredField( "repository" );
      field.setAccessible( true );
      Object repository = field.get( server );
      return repository instanceof Repository ? (Repository) repository : null;
    } catch ( ReflectiveOperationException | RuntimeException e ) {
      return null;
    }
  }
}
