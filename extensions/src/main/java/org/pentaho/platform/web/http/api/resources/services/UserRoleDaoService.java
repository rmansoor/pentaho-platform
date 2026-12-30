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



package org.pentaho.platform.web.http.api.resources.services;

import com.crosswalkdata.platform.security.AccountNames;
import org.pentaho.platform.api.audit.AuditEvent;
import org.pentaho.platform.engine.core.audit.AuditTrail;
import com.google.common.annotations.VisibleForTesting;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IAuthorizationAction;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IConfiguration;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.engine.ISystemConfig;
import org.pentaho.platform.api.engine.security.userroledao.IPentahoRole;
import org.pentaho.platform.api.engine.security.userroledao.IPentahoUser;
import org.pentaho.platform.api.engine.security.userroledao.IUserRoleDao;
import org.pentaho.platform.api.engine.security.userroledao.NotFoundException;
import org.pentaho.platform.api.engine.security.userroledao.UncategorizedUserRoleDaoException;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.plugin.services.messages.Messages;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.TenantUtils;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.repository2.userroledao.jackrabbit.security.DefaultPentahoPasswordEncoder;
import org.pentaho.platform.security.policy.rolebased.IRoleAuthorizationPolicyRoleBindingDao;
import org.pentaho.platform.security.policy.rolebased.RoleBindingStruct;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.pentaho.platform.security.policy.rolebased.actions.RepositoryCreateAction;
import org.pentaho.platform.security.policy.rolebased.actions.RepositoryReadAction;
import org.pentaho.platform.web.http.api.resources.LocalizedLogicalRoleName;
import org.pentaho.platform.web.http.api.resources.LogicalRoleAssignment;
import org.pentaho.platform.web.http.api.resources.LogicalRoleAssignments;
import org.pentaho.platform.web.http.api.resources.RoleListWrapper;
import org.pentaho.platform.web.http.api.resources.SystemRolesMap;
import org.pentaho.platform.web.http.api.resources.User;
import org.pentaho.platform.web.http.api.resources.UserListWrapper;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringTokenizer;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class UserRoleDaoService {
  private static final Log logger = LogFactory.getLog( UserRoleDaoService.class );
  private static final String PASS_VALIDATION_ERROR_WRONG_PASS = "UserRoleDaoService.PassValidationError_WrongPass";
  public static final String PUC_USER_PASSWORD_LENGTH = "PUC_USER_PASSWORD_LENGTH";
  public static final String PUC_USER_PASSWORD_REQUIRE_SPECIAL_CHARACTER = "PUC_USER_PASSWORD_REQUIRE_SPECIAL_CHARACTER";
  private static final String ALLOWED_CHARS = "^[a-zA-Z0-9_.,:;<>|!@#$%^&*()\\[\\]-]+$";
  private static final String ALLOWED_CHARS_LIST = "a-z A-Z 0-9 _ . , : ; < > | ! @ # $ % ^ & * ( ) [ ] -";
  private static final String SPEC_CHARS = "((?=.*[@#$%!]).{0,100})";
  private final Pattern allowedCharsPattern = Pattern.compile( ALLOWED_CHARS );
  private final Pattern specCharsPattern = Pattern.compile( SPEC_CHARS );

  private IUserRoleDao roleDao;
  private IAuthorizationPolicy policy;
  private IRoleAuthorizationPolicyRoleBindingDao roleBindingDao;
  private ISystemConfig systemConfig = PentahoSystem.get( ISystemConfig.class );

  public UserListWrapper getUsers() throws Exception {
    requireListAll();
    return new UserListWrapper( getRoleDao().getUsers() );
  }

  /** CWBA-952: every user or role name is for those who manage security; others search /api/userrolelist/search. */
  private void requireListAll() {
    if ( !canAdminister() ) {
      throw new SecurityException( com.crosswalkdata.platform.security.PrincipalLists.LIST_REFUSED );
    }
  }

  public RoleListWrapper getRolesForUser( String user ) throws UncategorizedUserRoleDaoException {
    if ( canAdminister() ) { // Fix for PPP-3840
      ITenant tenant = TenantUtils.getCurrentTenant();
      return new RoleListWrapper( getRoleDao().getUserRoles( tenant, user ) );
    } else {
      throw new SecurityException();
    }
  }

  public void assignRolesToUser( String userName, String roleNames )
      throws NotFoundException, UncategorizedUserRoleDaoException, SecurityException {
    if ( canAdminister() ) {
      StringTokenizer tokenizer = new StringTokenizer( roleNames, "\t" );
      Set<String> assignedRoles = new HashSet<>();
      ITenant tenant = TenantUtils.getCurrentTenant();

      //Build the set of roles the user already contians
      for ( IPentahoRole pentahoRole : getRoleDao().getUserRoles( tenant, userName ) ) {
        assignedRoles.add( pentahoRole.getName() );
      }
      //Append the parameter of roles
      while ( tokenizer.hasMoreTokens() ) {
        assignedRoles.add( tokenizer.nextToken() );
      }

      getRoleDao().setUserRoles( tenant, userName, assignedRoles.toArray( new String[assignedRoles.size()] ) );
      auditSecurity( userName, "roles added: " + roleNames.replace( '\t', ',' ) );
    } else {
      throw new SecurityException();
    }
  }

  public void removeRolesFromUser( String userName, String roleNames )
      throws NotFoundException, UncategorizedUserRoleDaoException, SecurityException {
    if ( canAdminister() ) {
      StringTokenizer tokenizer = new StringTokenizer( roleNames, "\t" );
      Set<String> assignedRoles = new HashSet<>();
      ITenant tenant = TenantUtils.getCurrentTenant();

      for ( IPentahoRole pentahoRole : getRoleDao().getUserRoles( tenant, userName ) ) {
        assignedRoles.add( pentahoRole.getName() );
      }
      while ( tokenizer.hasMoreTokens() ) {
        assignedRoles.remove( tokenizer.nextToken() );
      }
      getRoleDao().setUserRoles( tenant, userName, assignedRoles.toArray( new String[assignedRoles.size()] ) );
      auditSecurity( userName, "roles removed: " + roleNames.replace( '\t', ',' ) );
    } else {
      throw new SecurityException();
    }
  }

  public void createRole( String roleName ) throws Exception {
    if ( canAdminister() ) {
      if ( strNotEmpty( roleName ) ) {
        // CWBA-951: a plain-text name, said in the answer
        if ( !AccountNames.isValidRoleName( roleName ) ) {
          throw new ValidationFailedException( AccountNames.ROLE_RULE );
        }
        IUserRoleDao roleDao =
            PentahoSystem.get( IUserRoleDao.class, "userRoleDaoProxy", PentahoSessionHolder.getSession() );
        roleDao.createRole( null, roleName, "", new String[0] );
        auditSecurity( "role " + roleName, "role created" );
      } else {
        throw new ValidationFailedException();
      }
    } else {
      throw new SecurityException();
    }
  }

  public RoleListWrapper getRoles() throws UncategorizedUserRoleDaoException {
    requireListAll();
    return new RoleListWrapper( getRoleDao().getRoles() );
  }

  public UserListWrapper getRoleMembers( String roleName ) throws UncategorizedUserRoleDaoException, SecurityException {
    if ( canAdminister() ) {
      return new UserListWrapper( getRoleDao().getRoleMembers( TenantUtils.getCurrentTenant(), roleName ) );
    } else {
      throw new SecurityException();
    }
  }

  private boolean containsReservedChars( String username ) {
    StringBuffer reservedChars = new FileService().doGetReservedChars();
    return StringUtils.containsAny( username, reservedChars );
  }

  private boolean strNotEmpty( String str ) {
    return str != null && str.length() > 0;
  }

  private boolean userValid( User user ) {
    String name = user.getUserName();
    String pass = user.getPassword();

    boolean nameValid = strNotEmpty( name ) && !containsReservedChars( name );
    boolean passValid = strNotEmpty( pass );
    return nameValid && passValid;
  }

  private String decode( String toDecode ) {
    try {
      return URLDecoder.decode( toDecode.replace( "+", "%2B" ), "UTF-8" );
    } catch ( UnsupportedEncodingException e ) {
      return toDecode;
    }
  }

  public void createUser( User user ) throws Exception {
    if ( canAdminister() ) {
      // CWBA-951: a typed name that breaks the rule gets the rule as its answer, checked after decoding so an encoded
      // character can't slip past, and before the older reserved-character check, which answers without a reason
      if ( strNotEmpty( user.getUserName() ) && !AccountNames.isValidUserName( decode( user.getUserName() ).trim() ) ) {
        throw new ValidationFailedException( AccountNames.USER_RULE );
      }
      if ( userValid( user ) ) {

        String userName = decode( user.getUserName() ).trim();
        String password = user.getPassword();

        ValidationFailedException exception = validatePasswordFormat( password );
        if ( exception != null ) {
          throw exception;
        }

        IUserRoleDao roleDao =
            PentahoSystem.get( IUserRoleDao.class, "userRoleDaoProxy", PentahoSessionHolder.getSession() );
        roleDao.createUser( null, userName, password, "", new String[0] );
        auditSecurity( userName, "user created" );
      } else {
        throw new ValidationFailedException();
      }
    } else {
      throw new SecurityException( Messages.getInstance().getString( PASS_VALIDATION_ERROR_WRONG_PASS ) );
    }
  }

  private boolean inputValid( String userName, String newPass, String oldPass ) {
    boolean userNameValid = ( userName != null && userName.length() > 0 );
    boolean newPassValid = ( newPass != null && newPass.length() > 0 );
    boolean oldPassValid = ( oldPass != null && oldPass.length() > 0 );
    return userNameValid && newPassValid && oldPassValid;
  }

  private ValidationFailedException validatePasswordFormat( String password ) {

    int reqPassLength = 0;
    boolean isSpecCharReq = false;
    IConfiguration securityConfig = this.systemConfig.getConfiguration( "security" );
    try {
      String reqPassLengthStr = securityConfig.getProperties().getProperty( PUC_USER_PASSWORD_LENGTH );
      if ( !StringUtils.isEmpty( reqPassLengthStr ) ) {
        reqPassLength = Integer.parseInt( reqPassLengthStr );
      }
      String isSpecCharReqStr = securityConfig.getProperties().getProperty( PUC_USER_PASSWORD_REQUIRE_SPECIAL_CHARACTER );
      if ( !StringUtils.isEmpty( isSpecCharReqStr ) ) {
        isSpecCharReq = Boolean.parseBoolean( isSpecCharReqStr );
      }
    } catch ( IOException e ) {
      return new ValidationFailedException( Messages.getInstance().getString( "UserRoleDaoService.PassValidationError_ReadingSecProperties" ) );
    }

    Matcher specCharsMatcher = specCharsPattern.matcher( password );
    Matcher allowedCharsMatcher = allowedCharsPattern.matcher( password );
    String errorMsg = "New password must: ";
    ValidationFailedException exception;
    ArrayList<String> validationCriteria = new ArrayList<>();

    if ( reqPassLength > 0 ) {
      validationCriteria.add( Messages.getInstance().getString( "UserRoleDaoService.PassValidationError_Length", Integer.toString( reqPassLength ) ) );
    }
    if ( isSpecCharReq ) {
      validationCriteria.add( Messages.getInstance().getString( "UserRoleDaoService.PassValidationError_SpecChar" ) );
    }

    if ( !allowedCharsMatcher.matches() ) {
      validationCriteria.add( Messages.getInstance().getString( "UserRoleDaoService.PassValidationError_PermittedChars", ALLOWED_CHARS_LIST ) );
    }

    errorMsg = errorMsg + String.join( ", ", validationCriteria ) + ".";

    if ( ( password.length() >= reqPassLength )
      && allowedCharsMatcher.matches()
      && ( !isSpecCharReq || specCharsMatcher.matches() ) ) {

      return null;
    }

    exception = new ValidationFailedException( errorMsg );
    return exception;
  }

  private boolean credentialValid( IPentahoUser pentahoUser, String oldPass ) {
    if ( pentahoUser != null ) {
      DefaultPentahoPasswordEncoder encoder = new DefaultPentahoPasswordEncoder();
      return encoder.isPasswordValid( pentahoUser.getPassword(), oldPass, null );
    }
    return false;
  }

  public void changeUserPassword( final String userName, final String newPass, String oldPass ) throws Exception {
    if ( inputValid( userName, newPass, oldPass ) ) {

      ValidationFailedException exception = validatePasswordFormat( newPass );
      if ( exception != null ) {
        throw exception;
      }

      final IPentahoSession pentahoSession = PentahoSessionHolder.getSession();
      //You must be either an admin or trying to change your own password
      if ( canAdminister() || ( null != pentahoSession && userName.equals( pentahoSession.getName() ) ) ) {

        final IUserRoleDao roleDao =
            PentahoSystem.get( IUserRoleDao.class, "userRoleDaoProxy", pentahoSession );
        IPentahoUser pentahoUser = roleDao.getUser( null, userName );

        if ( credentialValid( pentahoUser, oldPass ) ) {
          SecurityHelper.getInstance().runAsSystem( new Callable<Void>() {
            @Override
            public Void call() throws Exception {
              roleDao.setPassword( null, userName, newPass );
              return null;
            }
          } );
          // recorded here, not inside: there the actor would be the system
          AuditTrail.record( AuditEvent.of( AuditEvent.SECURITY ).actor( pentahoSession.getName() ).target( userName )
            .detail( userName.equals( pentahoSession.getName() ) ? "own password changed" : "password changed" ) );
        } else {
          throw new SecurityException( Messages.getInstance().getString( PASS_VALIDATION_ERROR_WRONG_PASS ) );
        }
      } else {
        throw new SecurityException( Messages.getInstance().getString( PASS_VALIDATION_ERROR_WRONG_PASS ) );
      }
    } else {
      throw new ValidationFailedException();
    }
  }

  public void deleteUsers( String userNames )
      throws NotFoundException, UncategorizedUserRoleDaoException, SecurityException {
    if ( canAdminister() ) {
      StringTokenizer tokenizer = new StringTokenizer( userNames, "\t" );
      while ( tokenizer.hasMoreTokens() ) {
        IPentahoUser user = getRoleDao().getUser( null, tokenizer.nextToken() );
        if ( user != null ) {
          getRoleDao().deleteUser( user );
          auditSecurity( user.getUsername(), "user deleted" );
        }
      }
    } else {
      throw new SecurityException();
    }
  }

  public void deleteRoles( String roleNames ) throws SecurityException, UncategorizedUserRoleDaoException {
    if ( canAdminister() ) {
      StringTokenizer tokenizer = new StringTokenizer( roleNames, "\t" );
      while ( tokenizer.hasMoreTokens() ) {
        IPentahoRole role = getRoleDao().getRole( null, tokenizer.nextToken() );
        if ( role != null ) {
          getRoleDao().deleteRole( role );
          auditSecurity( "role " + role.getName(), "role deleted" );
        }
      }
    } else {
      throw new SecurityException();
    }
  }

  public SystemRolesMap getRoleBindingStruct( String locale ) throws SecurityException {
    if ( canAdminister() ) {
      RoleBindingStruct roleBindingStruct = getRoleBindingDao().getRoleBindingStruct( locale );
      SystemRolesMap systemRolesMap = new SystemRolesMap();
      Map<String, String> descriptions = getActionDescriptions( locale );
      Map<String, LocalizedLogicalRoleName.PluginGroup> groups = getPluginGroups();
      for ( Map.Entry<String, String> localalizeNameEntry : roleBindingStruct.logicalRoleNameMap.entrySet() ) {
        LocalizedLogicalRoleName name = new LocalizedLogicalRoleName( localalizeNameEntry.getKey(),
          localalizeNameEntry.getValue(), descriptions.get( localalizeNameEntry.getKey() ) );
        name.setGroup( groups.get( localalizeNameEntry.getKey() ) );
        systemRolesMap.getLocalizedRoleNames().add( name );
      }
      for ( Map.Entry<String, List<String>> logicalRoleAssignments : roleBindingStruct.bindingMap.entrySet() ) {
        systemRolesMap.getAssignments().add(
            new LogicalRoleAssignment( logicalRoleAssignments.getKey(), logicalRoleAssignments.getValue(), roleBindingStruct.immutableRoles.contains( logicalRoleAssignments.getKey() ) )
        );
      }
      return systemRolesMap;
    } else {
      throw new SecurityException();
    }
  }

  /** CWBA-1114: the plugin of each permission a plugin declares in its manifest, by permission name. */
  Map<String, LocalizedLogicalRoleName.PluginGroup> getPluginGroups() {
    Map<String, LocalizedLogicalRoleName.PluginGroup> groups = new HashMap<>();
    List<IAuthorizationAction> actions = PentahoSystem.getAll( IAuthorizationAction.class );
    if ( actions != null ) {
      for ( IAuthorizationAction action : actions ) {
        if ( action instanceof com.crosswalkdata.platform.pluginmgr.permissions.PluginPermissionAction p ) {
          groups.put( p.getName(), new LocalizedLogicalRoleName.PluginGroup( p.getPluginId(), p.getPluginName() ) );
        }
      }
    }
    return groups;
  }

  /**
   * CWBA-852: each permission's description in the given language, by permission name. Includes the permissions of
   * plugins. A permission without a description, or whose description can't be read, is left out: the console then
   * shows its own text.
   */
  Map<String, String> getActionDescriptions( String locale ) {
    Map<String, String> descriptions = new HashMap<>();
    List<IAuthorizationAction> actions = PentahoSystem.getAll( IAuthorizationAction.class );
    if ( actions == null ) {
      return descriptions;
    }
    for ( IAuthorizationAction action : actions ) {
      try {
        String description = action.getLocalizedDescription( locale );
        if ( description != null && !description.isBlank() ) {
          descriptions.put( action.getName(), description );
        }
      } catch ( RuntimeException e ) {
        // MissingResourceException and the like: no description for this one
        logger.debug( "No description for the permission " + action.getName(), e );
      }
    }
    return descriptions;
  }

  public void setLogicalRoles( LogicalRoleAssignments roleAssignments ) throws SecurityException {
    if ( canAdminister() ) {
      for ( LogicalRoleAssignment roleAssignment : roleAssignments.getAssignments() ) {
        getRoleBindingDao().setRoleBindings( roleAssignment.getRoleName(), roleAssignment.getLogicalRoles() );
        auditSecurity( "role " + roleAssignment.getRoleName(), "system permissions set: "
          + ( roleAssignment.getLogicalRoles() == null || roleAssignment.getLogicalRoles().isEmpty() ? "none"
            : String.join( ", ", roleAssignment.getLogicalRoles() ) ) );
      }
    } else {
      throw new SecurityException();
    }
  }

  public void updatePassword( User user, String administratorPassword ) throws ValidationFailedException  {
    final IPentahoSession pentahoSession = PentahoSessionHolder.getSession();

    AuthenticationProvider authenticator = PentahoSystem.get( AuthenticationProvider.class, pentahoSession );
    if ( authenticator == null ) {
      throw new SecurityException( "Authentication Provider not found, can not re-authenticate logged-in user" );
    }

    try {
      Authentication authentication = authenticator.authenticate( new UsernamePasswordAuthenticationToken( pentahoSession.getName(), administratorPassword ) );

      if ( authentication.isAuthenticated() ) {
        updatePassword( user );
      } else {
        throw new SecurityException( "Logged-in user re-authentication failed" );
      }
    } catch ( AuthenticationException e ) {
      throw new SecurityException( "Logged-in user re-authentication failed", e );
    } catch ( ValidationFailedException e ) {
      throw e;
    }
  }

  public void updatePassword( User user ) throws ValidationFailedException {
    if ( canAdminister() ) {
      String userName = decode( user.getUserName() );
      String password = user.getPassword();

      ValidationFailedException exception = validatePasswordFormat( password );
      if ( exception != null ) {
        throw exception;
      }

      IUserRoleDao roleDao =
          PentahoSystem.get( IUserRoleDao.class, "userRoleDaoProxy", PentahoSessionHolder.getSession() );
      IPentahoUser puser = roleDao.getUser( null, userName );
      if ( puser != null ) {
        roleDao.setPassword( null, userName, password );
        auditSecurity( userName, "password reset by an administrator" );
      } else {
        throw new SecurityException( "User not found" );
      }
    } else {
      throw new SecurityException( "Logged-in user is not authorized to change password" );
    }
  }

  private boolean canAdminister() {
    return getPolicy().isAllowed( RepositoryReadAction.NAME ) && getPolicy().isAllowed( RepositoryCreateAction.NAME )
        && ( getPolicy().isAllowed( AdministerSecurityAction.NAME ) );
  }

  private IRoleAuthorizationPolicyRoleBindingDao getRoleBindingDao() {
    if ( roleBindingDao == null ) {
      roleBindingDao = PentahoSystem.get( IRoleAuthorizationPolicyRoleBindingDao.class );
    }

    return roleBindingDao;
  }

  private IAuthorizationPolicy getPolicy() {
    if ( policy == null ) {
      policy = PentahoSystem.get( IAuthorizationPolicy.class );
    }

    return policy;
  }

  private IUserRoleDao getRoleDao() {
    if ( roleDao == null ) {
      roleDao = PentahoSystem.get( IUserRoleDao.class );
    }

    return roleDao;
  }

  @VisibleForTesting
  protected void setSystemConfig( ISystemConfig systemConfig ) {
    this.systemConfig = systemConfig;
  }

  public static class ValidationFailedException extends Exception {

    public ValidationFailedException() {
      super();
    }

    public ValidationFailedException( String message ) {
      super( message );
    }
  }


  /** CWBA-1020: a change to users, roles or permissions in the audit trail (never a password). */
  public static void auditSecurity( String target, String detail ) {
    AuditTrail.record( AuditEvent.of( AuditEvent.SECURITY ).target( target ).detail( detail ) );
  }
}
