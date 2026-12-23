/*
 * Copyright 2014-2026  the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 *  limitations under the License.
 */

package dev.jeka.plugins.pmd;

import dev.jeka.core.api.system.JkException;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the Java quality profile of a project from a SonarQube server, or from SonarQube Cloud.
 */
final class SonarClient {

    // The path of a project page, after the context path of the server
    private static final Pattern PAGE_PATH = Pattern.compile("/(dashboard|project|summary|component_measures|code|"
            + "security_hotspots|project_[a-z_]+)(/.*)?$");

    private final String serverUrl;

    private final String projectKey;

    private final String token;

    // Redirects are not followed, so that the token is sent to the specified server only
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();

    private SonarClient(String serverUrl, String projectKey, String token) {
        this.serverUrl = serverUrl;
        this.projectKey = projectKey;
        this.token = token;
    }

    /**
     * @param projectUrl URL of a page of the project, as 'https://sonar.my.org/dashboard?id=my-project'.
     * @param token      Can be blank for a public project.
     */
    static SonarClient of(String projectUrl, String token) {
        URI uri;
        try {
            uri = URI.create(projectUrl.trim());
        } catch (IllegalArgumentException e) {
            throw invalidUrl(projectUrl);
        }
        String key = queryParam(uri, "id");
        if (uri.getHost() == null || uri.getScheme() == null || !uri.getScheme().matches("https?") || key == null) {
            throw invalidUrl(projectUrl);
        }
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        Matcher matcher = PAGE_PATH.matcher(path);
        String contextPath = matcher.find() ? path.substring(0, matcher.start()) : path.replaceAll("/+$", "");
        String port = uri.getPort() == -1 ? "" : ":" + uri.getPort();
        return new SonarClient(uri.getScheme() + "://" + uri.getHost() + port + contextPath, key, token);
    }

    String serverUrl() {
        return serverUrl;
    }

    String projectKey() {
        return projectKey;
    }

    Profile javaProfile() {
        String component = text(get("api/components/show?component=" + encode(projectKey)));
        String organization = jsonString(component, "organization");   // SonarQube Cloud only
        String organizationParam = organization == null ? "" : "&organization=" + encode(organization);
        String profiles = text(get("api/qualityprofiles/search?language=java&project=" + encode(projectKey)
                + organizationParam));
        String name = jsonString(profiles, "name");
        if (name == null) {
            throw new JkException("No Java quality profile found for the project '%s' on %s.", projectKey, serverUrl);
        }
        return new Profile(name, get("api/qualityprofiles/backup?language=java&qualityProfile=" + encode(name)
                + organizationParam));
    }

    private byte[] get(String request) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(serverUrl + "/" + request))
                .timeout(Duration.ofSeconds(60));
        if (token != null && !token.isBlank()) {
            builder.header("Authorization", "Bearer " + token.trim());
        }
        HttpResponse<byte[]> response;
        try {
            response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new JkException("Can't reach the SonarQube server %s: %s", serverUrl, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new JkException("Interrupted while reading from the SonarQube server %s.", serverUrl);
        }
        int status = response.statusCode();
        if (status == 200) {
            return response.body();
        }
        String hint = "";
        if (status == 401 || status == 403 || status == 404) {
            hint = " Check the project URL, and that the token (property 'sonar.token' or environment variable "
                    + "SONAR_TOKEN) gives access to the project.";
        } else if (status >= 300 && status < 400) {
            hint = " The server redirects to " + response.headers().firstValue("Location").orElse("another URL")
                    + ": use the URL of the project there.";
        }
        String message = jsonString(text(response.body()), "msg");
        throw new JkException("%s", "SonarQube server " + serverUrl + " answered with status " + status + " to '"
                + request.substring(0, request.indexOf('?')) + "'" + (message == null ? "." : ": " + message)
                + hint);
    }

    // Returns the first string property having the specified name. Enough for the responses read here.
    static String jsonString(String json, String property) {
        Matcher matcher = Pattern.compile("\"" + property + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*+)\"").matcher(json);
        if (!matcher.find()) {
            return null;
        }
        String raw = matcher.group(1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            char escaped = raw.charAt(++i);
            switch (escaped) {
                case 'n' -> sb.append('\n');
                case 't' -> sb.append('\t');
                case 'r' -> sb.append('\r');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 'u' -> {
                    sb.append((char) Integer.parseInt(raw.substring(i + 1, i + 5), 16));
                    i += 4;
                }
                default -> sb.append(escaped);
            }
        }
        return sb.toString();
    }

    private static String queryParam(URI uri, String name) {
        if (uri.getRawQuery() != null) {
            for (String param : uri.getRawQuery().split("&")) {
                if (param.startsWith(name + "=") && param.length() > name.length() + 1) {
                    return URLDecoder.decode(param.substring(name.length() + 1), StandardCharsets.UTF_8);
                }
            }
        }
        return null;
    }

    private static JkException invalidUrl(String url) {
        return new JkException("%s", "'" + url + "' is not the URL of a SonarQube project. "
                + "Expected: https://<server>/dashboard?id=<project key>");
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String text(byte[] body) {
        return new String(body, StandardCharsets.UTF_8);
    }

    /**
     * A quality profile, with its content in the backup format.
     */
    record Profile(String name, byte[] xml) {
    }

}
