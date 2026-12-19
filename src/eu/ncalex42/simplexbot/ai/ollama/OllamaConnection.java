package eu.ncalex42.simplexbot.ai.ollama;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.json.JSONObject;

import eu.ncalex42.simplexbot.TimeUtil;
import eu.ncalex42.simplexbot.Util;
import eu.ncalex42.simplexbot.simplex.SimplexConnection;

public class OllamaConnection {

    public static String generateResponse(String ollamaPort, String model, String systemPrompt, String prompt,
            int maxPromptCharacterLimit, int readTimeoutMilliseconds, SimplexConnection simplexConnection,
            List<String> contactsForReporting, List<String> groupsForReporting) {

        if ((null == model) || model.isBlank()) {
            Util.logError("A.I. model is missing, ignoring request!", simplexConnection, contactsForReporting,
                    groupsForReporting);
            return null;
        }

        if (null == prompt) {
            Util.logError("Prompt is 'null', ignoring request!", simplexConnection, contactsForReporting,
                    groupsForReporting);
            return null;
        }

        final String effectivePrompt = truncatePrompt(prompt, maxPromptCharacterLimit, model, simplexConnection,
                contactsForReporting, groupsForReporting);

        HttpURLConnection connection = null;
        try {
            final JSONObject request = buildOllamaRequest(model, systemPrompt, effectivePrompt);

            final URL url = new URI(OllamaConstants.OLLAMA_URL_PREFIX + ollamaPort + OllamaConstants.OLLAMA_URL_POSTFIX)
                    .toURL();
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json; utf-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setDoOutput(true);
            connection.setReadTimeout(readTimeoutMilliseconds);

            try (BufferedOutputStream outputStream = new BufferedOutputStream(connection.getOutputStream())) {
                final byte[] data = request.toString().getBytes(StandardCharsets.UTF_8);
                outputStream.write(data, 0, data.length);
            }

            final long start = System.currentTimeMillis();

            String response = null;
            final int responseCode = connection.getResponseCode();

            if (HttpURLConnection.HTTP_OK == responseCode) {

                final StringBuilder responseBuilder = new StringBuilder();
                try (BufferedReader in = new BufferedReader(new InputStreamReader(connection.getInputStream()))) {
                    String line;
                    while ((line = in.readLine()) != null) {
                        responseBuilder.append(line);
                    }
                }
                response = responseBuilder.toString();

            } else {

                final StringBuilder errorBuilder = new StringBuilder();
                final InputStream errorStream = connection.getErrorStream();
                if (null != errorStream) {
                    try (BufferedReader in = new BufferedReader(new InputStreamReader(errorStream))) {
                        String line;
                        while ((line = in.readLine()) != null) {
                            errorBuilder.append(line);
                        }
                    }
                }
                final String errorMessage = errorBuilder.toString();

                Util.logError(
                        "Ollama returned an error for model '" + model + "': [" + responseCode + " "
                                + connection.getResponseMessage() + "] " + errorMessage + "\n\n**Prompt (length = "
                                + effectivePrompt.length() + " characters) started with:**\n"
                                + (effectivePrompt.length() <= 200 ? effectivePrompt
                                        : effectivePrompt.substring(0, 200) + " [...]"),
                        simplexConnection, contactsForReporting, groupsForReporting);
                return null;
            }

            final long stop = System.currentTimeMillis();

            final long durationInSeconds = (stop - start) / TimeUtil.MILLISECONDS_PER_SECOND;
            final long durationInMinutes = durationInSeconds / 60L;
            final String duration;
            if (durationInSeconds <= 60) {
                duration = "!2 " + durationInSeconds + "! second(s)";
            } else if (durationInMinutes < 5) {
                duration = "!5 " + durationInMinutes + "! minute(s)";
            } else if (durationInMinutes < 10) {
                duration = "!4 " + durationInMinutes + "! minutes";
            } else {
                duration = "!1 " + durationInMinutes + "! minutes";
            }

            Util.log(model + " response took " + duration + " for prompt with " + effectivePrompt.length()
                    + " characters", simplexConnection, contactsForReporting, groupsForReporting);

            if (null != response) {
                response = parseOllamaResponse(response);
            }

            return response;

        } catch (final Exception ex) {
            Util.logError(
                    "Unexpected exception while communicating with ollama model '" + model + "': "
                            + Util.getStackTraceAsString(ex) + "\n\n**Prompt (length = " + effectivePrompt.length()
                            + " characters) started with:**\n"
                            + (effectivePrompt.length() <= 100 ? effectivePrompt
                                    : effectivePrompt.substring(0, 100) + " [...]"),
                    simplexConnection, contactsForReporting, groupsForReporting);
            return null;

        } finally {
            if (null != connection) {
                connection.disconnect();
            }
        }
    }

    private static String truncatePrompt(String prompt, int maxPromptCharacterLimit, String model,
            SimplexConnection simplexConnection, List<String> contactsForReporting, List<String> groupsForReporting) {

        final String trimMarker = "[...]";
        String effectivePrompt = prompt;
        if ((maxPromptCharacterLimit > trimMarker.length()) && (prompt.length() > maxPromptCharacterLimit)) {
            effectivePrompt = trimMarker
                    + prompt.substring((prompt.length() - maxPromptCharacterLimit) + trimMarker.length());

            Util.logWarning(
                    "Prompt truncated from " + prompt.length() + " to " + maxPromptCharacterLimit
                            + " characters for model '" + model + "'!",
                    simplexConnection, contactsForReporting, groupsForReporting);
        }
        return effectivePrompt;
    }

    private static JSONObject buildOllamaRequest(String model, String systemPrompt, String prompt) {

        final JSONObject request = new JSONObject();
        request.put(OllamaConstants.MODEL_KEY, model.strip());
        request.put(OllamaConstants.PROMPT_KEY, prompt);
        request.put(OllamaConstants.STREAM_KEY, false);
        request.put(OllamaConstants.THINK_KEY, false);
        request.put(OllamaConstants.KEEP_ALIVE_KEY, 60);

        if ((null != systemPrompt) && !systemPrompt.isEmpty()) {
            request.put(OllamaConstants.SYSTEM_KEY, systemPrompt);
        }

        return request;
    }

    private static String parseOllamaResponse(String response) {
        final JSONObject responseJson = new JSONObject(response);
        return responseJson.getString(OllamaConstants.RESPONSE_KEY);
    }

    public static String sanitizeLlmOutput(String llmOutput, String secretPromptMarker) {

        llmOutput = (null == llmOutput) ? "" : llmOutput;
        secretPromptMarker = (null == secretPromptMarker) ? "" : secretPromptMarker;

        final String[] llmOutputSplit = llmOutput.split("</think>");
        final String llmOutputWithoutThinking = llmOutputSplit[llmOutputSplit.length - 1];

        final String sanitizedLlmOutput = llmOutputWithoutThinking.replace(secretPromptMarker, "").strip();

        if (sanitizedLlmOutput.replaceAll("(?U)[\\p{C}\\s]", "").isEmpty()) {
            return "";
        }

        return sanitizedLlmOutput;
    }
}
