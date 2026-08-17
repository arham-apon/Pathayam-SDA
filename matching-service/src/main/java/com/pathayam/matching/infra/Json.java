package com.pathayam.matching.infra;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

@Component
public class Json {

    private final ObjectMapper om;

    public Json(ObjectMapper om) {
        this.om = om;
    }

    public String write(Object o) {
        try {
            return om.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    public <T> T read(String x, Class<T> c) {
        try {
            return om.readValue(x, c);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }
}
