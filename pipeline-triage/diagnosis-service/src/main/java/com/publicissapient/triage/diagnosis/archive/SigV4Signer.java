package com.publicissapient.triage.diagnosis.archive;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * AWS Signature Version 4 for single S3 object requests, the protocol shared by S3, GCS (interoperability mode)
 * and MinIO. Object paths must consist of unreserved characters and slashes.
 */
final class SigV4Signer {

    private static final String SIGNING_ALGORITHM = "AWS4-HMAC-SHA256";
    private static final String AUTH_HEADER = "Authorization";
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private final String accessKey;
    private final String secretKey;
    private final String region;

    SigV4Signer(String accessKey, String secretKey, String region) {
        this.accessKey = accessKey;
        this.secretKey = secretKey;
        this.region = region;
    }

    /** Headers (without {@code Host}, which the HTTP client sets) that authorise the request. */
    Map<String, String> headers(String method, URI uri, byte[] body, Instant now) {
        var timestamp = TIMESTAMP.format(now);
        var payloadHash = hex(sha256(body));
        var signed = "host;x-amz-content-sha256;x-amz-date";
        var canonical = String.join("\n", method, uri.getRawPath(), "",
                "host:" + host(uri), "x-amz-content-sha256:" + payloadHash, "x-amz-date:" + timestamp, "",
                signed, payloadHash);
        var headers = new LinkedHashMap<String, String>();
        headers.put("x-amz-content-sha256", payloadHash);
        headers.put("x-amz-date", timestamp);
        headers.put(AUTH_HEADER, "%s Credential=%s/%s, SignedHeaders=%s, Signature=%s".formatted(
                SIGNING_ALGORITHM, accessKey, scope(timestamp), signed, signature(timestamp, canonical)));
        return headers;
    }

    URI presignGet(URI uri, Duration ttl, Instant now) {
        var timestamp = TIMESTAMP.format(now);
        var query = new TreeMap<String, String>();
        query.put("X-Amz-Algorithm", SIGNING_ALGORITHM);
        query.put("X-Amz-Credential", accessKey + "/" + scope(timestamp));
        query.put("X-Amz-Date", timestamp);
        query.put("X-Amz-Expires", Long.toString(ttl.toSeconds()));
        query.put("X-Amz-SignedHeaders", "host");
        var encoded = query.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        var canonical = String.join("\n", "GET", uri.getRawPath(), encoded, "host:" + host(uri), "",
                "host", "UNSIGNED-PAYLOAD");
        return URI.create(uri + "?" + encoded + "&X-Amz-Signature=" + signature(timestamp, canonical));
    }

    private static String host(URI uri) {
        int port = uri.getPort();
        boolean standard = port == -1 || port == ("https".equals(uri.getScheme()) ? 443 : 80);
        return standard ? uri.getHost() : uri.getHost() + ":" + port;
    }

    private String scope(String timestamp) {
        return timestamp.substring(0, 8) + "/" + region + "/s3/aws4_request";
    }

    private String signature(String timestamp, String canonicalRequest) {
        var toSign = String.join("\n", SIGNING_ALGORITHM, timestamp, scope(timestamp),
                hex(sha256(canonicalRequest.getBytes(StandardCharsets.UTF_8))));
        var key = hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), timestamp.substring(0, 8));
        key = hmac(hmac(hmac(key, region), "s3"), "aws4_request");
        return hex(hmac(key, toSign));
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }
}
