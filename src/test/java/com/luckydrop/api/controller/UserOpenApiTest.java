package com.luckydrop.api.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles({"local", "test"})
@AutoConfigureMockMvc
class UserOpenApiTest {
    @Autowired MockMvc mvc;

    @Test
    void userContractIsGenerated() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/user'].get.operationId").value("getCurrentUser"))
                .andExpect(jsonPath("$.paths['/user'].get.summary").value("현재 사용자 조회"))
                .andExpect(jsonPath("$.paths['/user'].put.operationId").value("updateCurrentUser"))
                .andExpect(jsonPath("$.paths['/user'].put.summary").value("현재 사용자 정보 수정"))
                .andExpect(jsonPath("$.components.schemas.UserInfo.properties.name.type", containsInAnyOrder("string", "null")))
                .andExpect(jsonPath("$.components.schemas.UserInfo.properties.profileCompleted.type").value("boolean"))
                .andExpect(jsonPath("$.components.schemas.UserInfo.required", hasItem("profileCompleted")))
                .andExpect(jsonPath("$.components.schemas.UserInfo.properties.createdAt.type").value("string"))
                .andExpect(jsonPath("$.components.schemas.UserRequest.required", hasItem("name")));
    }
}
