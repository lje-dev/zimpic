package com.zimpic.backend.client.kakao;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;


@Configuration
public class KakaoClientConfig {

    @Bean
    public RestClient kakaoRestClient(
        RestClient.Builder builder,
        @Value("${kakao.rest-api-key}") String restApiKey,
        @Value("${kakao.connect-timeout}") Duration connectTimeout,
        @Value("${kakao.read-timeout}") Duration readTimeout
    ) {
        HttpClientSettings settings = HttpClientSettings.defaults().withTimeouts(connectTimeout, readTimeout);
        ClientHttpRequestFactory requestFactory = ClientHttpRequestFactoryBuilder.simple().build(settings);


        // 모든 kakao요청 공통 인증 헤더를 기본값으로 설정
        return builder
        .defaultHeader("Authorization", "KakaoAK" + restApiKey)
        .requestFactory(requestFactory)
        .build();
    }
}
