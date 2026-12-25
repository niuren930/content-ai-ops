package com.contentaiops.platform;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.apache.ibatis.session.SqlSessionFactory;
import com.contentaiops.platform.interfaces.rest.system.HealthController;

@WebMvcTest(HealthController.class)
class HealthControllerTest {
    @MockBean
    private SqlSessionFactory sqlSessionFactory;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void returnsApiHealth() throws Exception {
        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.service").value("content-ai-ops-api"))
                .andExpect(jsonPath("$.data.status").value("UP"))
                .andExpect(jsonPath("$.data.version").value("0.1.0-SNAPSHOT"));
    }
}

