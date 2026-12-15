package edu.campus.library;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnWebApplication
@ConditionalOnProperty(prefix = "library.recommendation.chat", name = {"enabled", "manage-local-process"}, havingValue = "true")
class LocalChatProcess {
    private static final Logger LOG = LoggerFactory.getLogger(LocalChatProcess.class);

    private final String url;

    LocalChatProcess(@Value("${library.recommendation.chat.url}") String url) {
        this.url = url;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        URI endpoint = URI.create(url.strip());
        int port = endpoint.getPort();
        if (!System.getProperty("os.name").startsWith("Windows") || !"http".equalsIgnoreCase(endpoint.getScheme())
                || !"127.0.0.1".equals(endpoint.getHost()) || port < 1024 || port > 65535) {
            LOG.warn("Managed local Chat requires Windows and an HTTP endpoint on 127.0.0.1 with an explicit port.");
            return;
        }

        Path script = Path.of("scripts", "rag", "Start-LocalChat.ps1").toAbsolutePath();
        if (!Files.isRegularFile(script)) {
            LOG.warn("Local Chat startup script was not found. Run the backend from the project root.");
            return;
        }
        try {
            new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-File", script.toString(),
                    "-Port", Integer.toString(port), "-BackendProcessId", Long.toString(ProcessHandle.current().pid()))
                    .inheritIO().start();
        } catch (IOException exception) {
            LOG.warn("Could not invoke the local Chat startup script.", exception);
        }
    }
}
