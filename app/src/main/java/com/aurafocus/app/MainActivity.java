package com.aurafocus.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.ConsoleMessage;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebSettings;
import android.widget.TextView;
import java.io.PrintWriter;
import java.io.StringWriter;

public class MainActivity extends Activity {
    private WebView webView;
    private String lastConsoleMessage = "No JavaScript console error captured.";
    private SharedPreferences diagnostics;

    private void mark(String stage) {
        if (diagnostics != null) diagnostics.edit().putString("last_stage", stage).commit();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        diagnostics = getSharedPreferences("startup_diagnostics", MODE_PRIVATE);

        String previousCrash = diagnostics.getString("uncaught_error", null);
        String previousStage = diagnostics.getString("last_stage", null);
        if (previousCrash != null) {
            diagnostics.edit().remove("uncaught_error").remove("last_stage").commit();
            showDiagnostic("Previous launch crashed (Java exception)", previousCrash);
            return;
        }
        if (previousStage != null) {
            diagnostics.edit().remove("last_stage").commit();
            showDiagnostic("Previous launch stopped unexpectedly",
                "The app did not finish loading. Last recorded startup stage: " + previousStage
                + "\nNo Java exception was captured. This can indicate a native crash or system termination.");
            return;
        }

        Thread.UncaughtExceptionHandler systemHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            StringWriter writer = new StringWriter();
            error.printStackTrace(new PrintWriter(writer));
            diagnostics.edit().putString("uncaught_error",
                thread.getName() + ": " + writer.toString()).commit();
            if (systemHandler != null) systemHandler.uncaughtException(thread, error);
        });

        try {
            mark("onCreate entered");
            // Do not access WindowInsetsController here: the DecorView may not
            // be attached yet on some Android builds.
            mark("creating WebView");
            webView = new WebView(this);
            webView.setBackgroundColor(0xFF1F3747);
            webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
            webView.setVerticalScrollBarEnabled(false);
            webView.setHorizontalScrollBarEnabled(false);

            webView.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String url) {
                    super.onPageFinished(view, url);
                    diagnostics.edit().remove("last_stage").commit();
                }

                @Override
                public void onReceivedError(WebView view, WebResourceRequest request,
                                            WebResourceError error) {
                    super.onReceivedError(view, request, error);
                    if (request.isForMainFrame()) {
                        showDiagnostic("Main page failed to load",
                            "Error code: " + error.getErrorCode()
                            + "\nDescription: " + error.getDescription());
                    }
                }

                @Override
                public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    String reason = detail.didCrash()
                        ? "The Android WebView renderer crashed."
                        : "The Android system terminated the WebView renderer.";
                    showDiagnostic("WebView renderer stopped", reason);
                    return true;
                }
            });

            webView.setWebChromeClient(new WebChromeClient() {
                @Override
                public boolean onConsoleMessage(ConsoleMessage message) {
                    lastConsoleMessage = message.message()
                        + "\nSource: " + message.sourceId()
                        + "\nLine: " + message.lineNumber()
                        + "\nLevel: " + message.messageLevel();
                    return true;
                }
            });

            mark("configuring WebView settings");
            WebSettings settings = webView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setDatabaseEnabled(true);
            settings.setLoadWithOverviewMode(true);
            settings.setUseWideViewPort(true);
            settings.setMediaPlaybackRequiresUserGesture(false);
            settings.setSupportZoom(false);
            settings.setBuiltInZoomControls(false);
            settings.setDisplayZoomControls(false);
            settings.setAllowFileAccess(true);
            settings.setAllowContentAccess(true);

            mark("setting content view");
            setContentView(webView);
            mark("loading local HTML");
            webView.loadUrl("file:///android_asset/index.html");

            // Apply immersive mode only after the content view has been attached.
            View decor = getWindow() != null ? getWindow().getDecorView() : null;
            if (decor != null) {
                decor.post(() -> {
                    if (!isFinishing()) enterImmersiveMode();
                });
            }
        } catch (Throwable error) {
            showDiagnostic("AuraFocus startup failed",
                error.getClass().getSimpleName() + ": " + error.getMessage());
        }
    }

    private void showDiagnostic(String title, String detail) {
        try {
            TextView message = new TextView(this);
            message.setTextColor(0xFFFFFFFF);
            message.setTextSize(15);
            message.setTextIsSelectable(true);
            message.setPadding(32, 48, 32, 32);
            message.setBackgroundColor(0xFF1F3747);
            message.setText("AuraFocus diagnostic\n\n" + title + "\n\n"
                + detail + "\n\nLast JavaScript console message:\n"
                + lastConsoleMessage);
            setContentView(message);
        } catch (Throwable ignored) {
            // Preserve the original startup failure for the next launch.
        }
        if (webView != null) {
            WebView oldView = webView;
            webView = null;
            oldView.destroy();
        }
    }

    private void enterImmersiveMode() {
        Window window = getWindow();
        if (window == null) return;

        View decor = window.getDecorView();
        if (decor == null) return;

        if (android.os.Build.VERSION.SDK_INT >= 30 && decor.isAttachedToWindow()) {
            WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            // Safe fallback before attachment and on older Android versions.
            decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            try {
                enterImmersiveMode();
            } catch (Throwable error) {
                showDiagnostic("Immersive mode failed",
                    error.getClass().getSimpleName() + ": " + error.getMessage());
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (diagnostics != null && isFinishing()) diagnostics.edit().remove("last_stage").commit();
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
