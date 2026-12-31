/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security.web.spring;

import org.springframework.beans.factory.xml.NamespaceHandlerSupport;

/**
 * Spring XML namespace handler for {@code http://www.pentaho.com/schema/security-web} (prefix
 * {@code hsw:}), the owned replacement for the proprietary {@code swm:} namespace.
 * <p>
 * Supported elements: {@code regex-request-matcher}, {@code or-request-matcher},
 * {@code all-request-matcher}, {@code none-request-matcher}.
 */
public class SecurityWebNamespaceHandler extends NamespaceHandlerSupport {

  @Override
  public void init() {
    registerBeanDefinitionParser( "regex-request-matcher", new RegexRequestMatcherBeanDefinitionParser() );
    registerBeanDefinitionParser( "or-request-matcher", new OrRequestMatcherBeanDefinitionParser() );
    registerBeanDefinitionParser( "all-request-matcher", new ConstantRequestMatcherBeanDefinitionParser( true ) );
    registerBeanDefinitionParser( "none-request-matcher", new ConstantRequestMatcherBeanDefinitionParser( false ) );
  }
}
