package com.pathayam.rider.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(RiderProperties.class)
public class PropertiesEnableConfig {
}
