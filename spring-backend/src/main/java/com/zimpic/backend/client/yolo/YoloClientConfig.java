package com.zimpic.backend.client.yolo;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Configuration
// Spring 설정 클래스를 나타내는 어노테이션:
// Spring이 시작 시 이 클래스를 읽도록 함.
// 아래 Bean 메서드 객체를 생성해 컨테이너에 등록함
public class YoloClientConfig {

  @Bean
  public RestClient yoloRestClient(
      RestClient.Builder builder,
      @Value("${yolo.base-url}") String baseUrl,
      @Value("${yolo.connect-timeout}") Duration connectTimeout,
      @Value("${yolo.read-timeout}") Duration readTimeout
  ){
    // FastAPi 연결(connectTimeout)과 추론 응답을 기다릴(readTimeout) 최대 시간을 설정
    HttpClientSettings settings = HttpClientSettings.defaults().withTimeouts(connectTimeout, readTimeout);

    // 설정한 시간을 Http요청 구현체에 반영
    ClientHttpRequestFactory requestFactory = ClientHttpRequestFactoryBuilder.simple().build(settings);

    // RestClient (Rest요청(client)을 할 수 있도록 만든 객체) 생성 및 반환
    return builder
        .baseUrl(baseUrl)
        .requestFactory(requestFactory)
        .build();
  }

}
