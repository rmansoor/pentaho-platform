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
 * Copyright (c) 2020 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.plugin.services.security.userrole;

import net.sf.ehcache.Ehcache;
import net.sf.ehcache.Element;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.security.core.userdetails.UserCache;
import org.springframework.security.core.userdetails.UserDetails;

public class PentahoEhCacheBasedUserCache implements UserCache {

  private static final Log logger = LogFactory.getLog( PentahoEhCacheBasedUserCache.class );
  private Ehcache cache;
  private boolean caseSensitive = false;

  public boolean isCaseSensitive() {
    return caseSensitive;
  }

  public void setCaseSensitive( boolean caseSensitive ) {
    this.caseSensitive = caseSensitive;
  }

  public Ehcache getCache() {
    return cache;
  }

  /**
   * @throws IllegalArgumentException if the cache is null, so a missing cache fails at startup
   */
  public void setCache( Ehcache cache ) {
    if ( cache == null ) {
      throw new IllegalArgumentException( "The user cache is missing: no EhCache cache was provided "
        + "(check that a cache named 'userCache' is defined in ehcache.xml)" );
    }
    this.cache = cache;
  }

  private String key( String username ) {
    return caseSensitive ? username : username.toLowerCase();
  }

  @Override public UserDetails getUserFromCache( String username ) {
    Element element = cache.get( key( username ) );
    if ( logger.isDebugEnabled() ) {
      logger.debug( "Cache hit: " + ( element != null ) + "; username: " + username );
    }
    return element == null ? null : (UserDetails) element.getObjectValue();
  }

  @Override public void putUserInCache( UserDetails user ) {
    Element element = new Element( key( user.getUsername() ), user );
    if ( logger.isDebugEnabled() ) {
      logger.debug( "Cache put: " + element.getKey() );
    }

    cache.put( element );
  }

  @Override public void removeUserFromCache( String username ) {
    cache.remove( key( username ) );
  }
}
