package com.zimpic.backend.client.kakao;

import java.math.BigDecimal;
import java.math.RoundingMode;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.zimpic.backend.client.kakao.dto.kakaoAddressResponse;

import lombok.extern.slf4j.Slf4j;

@Slf4j
@Component
public class KakaoDistanceClient {

    private final RestClient kakaoRestClient;
    private final String geocodeUrl;
    private final String directionsUrl;

    public KakaoDistanceClient(
        RestClient kakaoRestClient,
        @Value("${kakao.geocode-url}") String geocodeUrl,
        @Value("${kakao.directions-url}") String directionsUrl
    ) { 
        this.kakaoRestClient = kakaoRestClient;
        this.geocodeUrl = geocodeUrl;
        this.directionsUrl = directionsUrl;
    }

    // 출발지&도착지 넣어서 이동거리 구하기
    public BigDecimal calculateDistanceKm(String originAddress, String destAddress) {
        kakaoAddressResponse.Document origin = geocode(originAddress);
        kakaoAddressResponse.Document dest = geocode(destAddress);

        long meters = directionsDistanceMeters(origin, dest);
        
        return BigDecimal
        .valueOf(meters)
        .divide(BigDecimal.valueOf(1000), 2, RoundingMode.HALF_UP);
    }

    // 주소를 좌표로 변경
    private KakaoAddressResponse.Document geocode(String address) {
        try {
            String
        }
    }
}
