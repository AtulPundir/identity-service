package com.myapp.identityservice.support;

import com.myapp.identityservice.config.JacksonConfig;
import com.myapp.identityservice.security.JwtTokenProvider;
import com.myapp.identityservice.security.SecurityConfig;
import com.myapp.identityservice.security.SecurityUtils;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

/**
 * Pulls the real security chain (JWT + API key filters, method security) and the
 * production ObjectMapper into @WebMvcTest slices so controller tests exercise
 * the same authentication/authorization rules as production.
 */
@TestConfiguration
@Import({SecurityConfig.class, JwtTokenProvider.class, SecurityUtils.class, JacksonConfig.class})
public class WebMvcSecurityTestConfig {
}
