package com.scholarmba.ai.project.service;

import com.scholarmba.ai.project.model.ProjectConfigurationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class EnvironmentUrlValidator {
    private final Set<String> allowedRunnerHosts;

    public EnvironmentUrlValidator(@Value("${edupilot.allowed-runner-hosts:web}") String allowedRunnerHosts) {
        this.allowedRunnerHosts = Arrays.stream(allowedRunnerHosts.split(","))
                .map(value -> value.trim().toLowerCase(Locale.ROOT))
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    public String validateBrowserUrl(String value) {
        return validate(value, true);
    }

    public String validateRunnerUrl(String value) {
        String normalized = validate(value, false);
        URI uri = URI.create(normalized);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (!allowedRunnerHosts.contains(host)) {
            rejectInternalAddress(host);
        }
        return normalized;
    }

    private String validate(String value, boolean browserUrl) {
        try {
            URI uri = new URI(value).normalize();
            if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                    || uri.getQuery() != null) {
                throw new ProjectConfigurationException("URL d environnement invalide");
            }
            if (!browserUrl && ("localhost".equalsIgnoreCase(uri.getHost())
                    || uri.getHost().endsWith(".localhost")) && !allowedRunnerHosts.contains("localhost")) {
                throw new ProjectConfigurationException("localhost ne designe pas la cible depuis Robot Runner");
            }
            String normalized = uri.toASCIIString();
            return normalized.endsWith("/") ? normalized.substring(0, normalized.length() - 1) : normalized;
        } catch (URISyntaxException | IllegalArgumentException exception) {
            throw new ProjectConfigurationException("URL d environnement invalide");
        }
    }

    private boolean isLocalOrPrivateLiteral(String host) {
        return host.equals("localhost") || host.equals("127.0.0.1") || host.equals("::1")
                || host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.")
                || host.matches("172\\.(1[6-9]|2[0-9]|3[01])\\..*");
    }

    private void rejectInternalAddress(String host) {
        if (isLocalOrPrivateLiteral(host)) {
            throw new ProjectConfigurationException("URL Runner vers une adresse interne non autorisee");
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                        || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                        || address.isMulticastAddress()) {
                    throw new ProjectConfigurationException("URL Runner vers une adresse interne non autorisee");
                }
            }
        } catch (UnknownHostException exception) {
            throw new ProjectConfigurationException("Hote Runner impossible a resoudre");
        }
    }
}
