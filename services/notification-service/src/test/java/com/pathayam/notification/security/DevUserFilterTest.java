package com.pathayam.notification.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DevUserFilterTest {

    @Test
    void parseRolesSplitsAndPrefixes() {
        List<SimpleGrantedAuthority> authorities = DevUserFilter.parseRoles("RIDER,DRIVER");
        assertThat(authorities).extracting(SimpleGrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_RIDER", "ROLE_DRIVER");
    }

    @Test
    void parseRolesHandlesBlank() {
        assertThat(DevUserFilter.parseRoles(null)).isEmpty();
        assertThat(DevUserFilter.parseRoles("  ")).isEmpty();
        assertThat(DevUserFilter.parseRoles("")).isEmpty();
    }

    @Test
    void parseRolesTrimsEntries() {
        assertThat(DevUserFilter.parseRoles(" ADMIN , RIDER ")).extracting(SimpleGrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_RIDER");
    }
}
