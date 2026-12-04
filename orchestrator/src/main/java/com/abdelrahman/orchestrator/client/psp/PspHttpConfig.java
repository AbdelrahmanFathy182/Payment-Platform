package com.abdelrahman.orchestrator.client.psp;

import java.net.http.HttpClient;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import com.abdelrahman.orchestrator.client.psp.simulation.PspSimulationInterceptor;
import com.abdelrahman.orchestrator.client.psp.simulation.PspSimulationRandomizer;
import com.abdelrahman.orchestrator.config.OrchestratorProperties;

import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
class PspHttpConfig {

    @Bean
    RestClient pspRestClient(OrchestratorProperties properties) {
        OrchestratorProperties.Psp psp = properties.psp();
        OrchestratorProperties.Basic credentials = properties.credentials().psp();

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(psp.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(psp.readTimeout());

        return RestClient.builder()
                .baseUrl(psp.baseUrl().toString())
                .requestFactory(requestFactory)
                .defaultHeaders(headers -> headers.setBasicAuth(credentials.username(), credentials.password()))
                .requestInterceptor(new PspSimulationInterceptor(new PspSimulationRandomizer()))
                .build();
    }

    @Bean
    PspClient pspClient(RestClient pspRestClient, ObjectMapper objectMapper) {
        return new HttpPspClient(pspRestClient, objectMapper);
    }
}
