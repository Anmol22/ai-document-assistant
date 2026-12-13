package dev.docassistant.gateway;

import com.openai.core.RequestOptions;
import com.openai.core.Timeout;
import com.openai.core.http.Headers;
import com.openai.core.http.HttpClient;
import com.openai.core.http.HttpMethod;
import com.openai.core.http.HttpRequest;
import com.openai.core.http.HttpRequestBody;
import com.openai.core.http.HttpResponse;
import com.openai.errors.OpenAIIoException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

/**
 * The OpenAI SDK transport for the gateway, on OkHttp, that never follows a redirect (review R-02).
 *
 * <p>OkHttp follows redirects by default, and a 307 or 308 would re-send the request body (document
 * text, chunks, questions) to whatever host the {@code Location} header names, past the allow-list
 * that {@link ModelEndpointGuard} enforces on the configured base URLs. Here both {@code
 * followRedirects} and {@code followSslRedirects} are off, so a 3xx comes back to the SDK as an
 * ordinary non-success status and the gateway turns it into a {@link ModelUnavailableException}.
 *
 * <p>LM Studio needs no key, so the SDK's {@code Authorization} header is never sent. Timeouts are
 * the client defaults unless the SDK passes per-request ones.
 */
final class NoRedirectHttpClient implements HttpClient {

    private static final String AUTHORIZATION = "authorization";

    private final OkHttpClient okHttp;

    NoRedirectHttpClient(Timeout timeout) {
        this.okHttp = new OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                // Recovers stale pooled connections only; the gateway owns all other retries.
                .retryOnConnectionFailure(true)
                .connectTimeout(timeout.connect())
                .readTimeout(timeout.read())
                .writeTimeout(timeout.write())
                .callTimeout(timeout.request())
                .build();
    }

    /** True when the underlying client could follow any redirect; always false. */
    boolean followsRedirects() {
        return okHttp.followRedirects() || okHttp.followSslRedirects();
    }

    @Override
    public HttpResponse execute(HttpRequest request, RequestOptions requestOptions) {
        try {
            return toHttpResponse(newCall(request, requestOptions).execute());
        } catch (IOException e) {
            throw new OpenAIIoException("Request failed", e);
        } finally {
            closeBody(request);
        }
    }

    @Override
    public CompletableFuture<HttpResponse> executeAsync(HttpRequest request, RequestOptions requestOptions) {
        CompletableFuture<HttpResponse> future = new CompletableFuture<>();
        Call call = newCall(request, requestOptions);
        call.enqueue(new Callback() {
            @Override
            public void onResponse(Call c, Response response) {
                future.complete(toHttpResponse(response));
            }

            @Override
            public void onFailure(Call c, IOException e) {
                future.completeExceptionally(new OpenAIIoException("Request failed", e));
            }
        });
        future.whenComplete((unused, error) -> {
            if (error instanceof CancellationException) {
                call.cancel();
            }
            closeBody(request);
        });
        return future;
    }

    @Override
    public void close() {
        okHttp.dispatcher().executorService().shutdown();
        okHttp.connectionPool().evictAll();
    }

    private Call newCall(HttpRequest request, RequestOptions requestOptions) {
        OkHttpClient client = okHttp;
        Timeout perCall = requestOptions.getTimeout();
        if (perCall != null) {
            client = okHttp.newBuilder()
                    .connectTimeout(perCall.connect())
                    .readTimeout(perCall.read())
                    .writeTimeout(perCall.write())
                    .callTimeout(perCall.request())
                    .build();
        }
        return client.newCall(toOkHttpRequest(request));
    }

    private static Request toOkHttpRequest(HttpRequest request) {
        RequestBody body = toOkHttpBody(request.body());
        if (body == null && requiresBody(request.method())) {
            body = RequestBody.create(new byte[0], null);
        }
        Request.Builder builder =
                new Request.Builder().url(request.url()).method(request.method().name(), body);
        Headers headers = request.headers();
        for (String name : headers.names()) {
            if (name.toLowerCase(Locale.ROOT).equals(AUTHORIZATION)) {
                continue;
            }
            for (String value : headers.values(name)) {
                builder.addHeader(name, value);
            }
        }
        return builder.build();
    }

    private static boolean requiresBody(HttpMethod method) {
        return method == HttpMethod.POST || method == HttpMethod.PUT || method == HttpMethod.PATCH;
    }

    private static RequestBody toOkHttpBody(HttpRequestBody source) {
        if (source == null) {
            return null;
        }
        MediaType mediaType = source.contentType() == null ? null : MediaType.parse(source.contentType());
        long length = source.contentLength();
        return new RequestBody() {
            @Override
            public MediaType contentType() {
                return mediaType;
            }

            @Override
            public long contentLength() {
                return length;
            }

            @Override
            public boolean isOneShot() {
                return !source.repeatable();
            }

            @Override
            public void writeTo(BufferedSink sink) {
                source.writeTo(sink.outputStream());
            }
        };
    }

    private static HttpResponse toHttpResponse(Response response) {
        Headers.Builder builder = Headers.builder();
        okhttp3.Headers okHeaders = response.headers();
        for (int i = 0; i < okHeaders.size(); i++) {
            builder.put(okHeaders.name(i), okHeaders.value(i));
        }
        Headers headers = builder.build();
        return new HttpResponse() {
            @Override
            public int statusCode() {
                return response.code();
            }

            @Override
            public Headers headers() {
                return headers;
            }

            @Override
            public InputStream body() {
                return Objects.requireNonNull(response.body()).byteStream();
            }

            @Override
            public void close() {
                Objects.requireNonNull(response.body()).close();
            }
        };
    }

    private static void closeBody(HttpRequest request) {
        HttpRequestBody body = request.body();
        if (body != null) {
            body.close();
        }
    }
}
