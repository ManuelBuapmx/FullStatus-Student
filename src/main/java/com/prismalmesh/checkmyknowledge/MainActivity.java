package com.prismalmesh.checkmyknowledge;

import android.app.Activity;
import android.os.Bundle;
import android.os.Build;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * FullStatus Student · Propiedad intelectual de PRISMAL MESH. Todos los derechos reservados.
 *
 * Única Activity de la app. Es un "cascarón" nativo que:
 *   1. Muestra en un WebView la app real del alumno (assets/index.html).
 *   2. Hace cumplir las reglas anti-trampa que HTML/JS no puede hacer solo:
 *      bloquear capturas, detectar que la app pierde el foco e ignorar el
 *      botón Atrás.
 *
 * REGLA CENTRAL: mientras el examen está activo (examenActivo == true),
 * cualquier cosa sospechosa llama a anularExamen(), que CIERRA la app por
 * completo. Al reabrirla, el alumno empieza de cero. No hay "pausa".
 *
 * COMUNICACIÓN CON index.html: el JS llama a los métodos de la clase Puente
 * (expuesta como window.Android). iniciarExamen() y terminarExamen() marcan
 * el inicio y fin del periodo vigilado. Si cambias sus nombres, cambia
 * también las llamadas en assets/index.html.
 *
 * HILOS: los callbacks de Puente llegan en un hilo del WebView, NO en el
 * principal. Por eso tocan estado vía runOnUiThread().
 *
 * CAMBIOS (2/oct/2026): index.html se carga con origen https (loadDataWithBaseURL).
 * El origen ya NO es "https://www.youtube.com" (la página se hacía pasar por
 * YouTube y el reproductor respondía error 152-4). Ahora es "https://" + el
 * package de la app, que es como YouTube pide que se identifique una app que
 * embebe sus videos. Ver origenBase().
 *
 * CAMBIO (10/oct/2026): archivo restaurado completo y sin contenido duplicado
 * (el build de GitHub Actions fallaba con "class, interface, enum, or record
 * expected" por llaves desbalanceadas). Sin cambios de comportamiento.
 *
 * CAMBIO (11/oct/2026): se ELIMINÓ por completo la defensa del sensor de
 * proximidad y su modo de depuración (DEPURAR_SENSOR, Toast, Handler): la
 * investigación se abandonó porque en pruebas reales nunca anuló el examen.
 * Las demás reglas anti-trampa no cambian.
 *
 * CAMBIO (11/oct/2026, 2): el puente JS tiene un método nuevo, firmar(), que calcula la firma
 * HMAC-SHA256 que el servidor exige en iniciar_intento, obtener_preguntas, guardar_progreso y
 * calificar_examen. La clave (BuildConfig.FIRMA_SECRETO, que llega del secreto de GitHub
 * CMK_FIRMA_SECRETO) vive solo dentro del APK y nunca se expone al JS.
 */
public class MainActivity extends Activity {

    private WebView webView;

    // ------------------------------------------------------------------
    // ORIGEN "https" PARA LA PÁGINA (necesario para los videos de YouTube)
    // ------------------------------------------------------------------
    // Una página file:// no tiene origen ni Referer válidos, y YouTube rechaza
    // reproducir videos embebidos así (error de configuración 153). Por eso
    // index.html se lee de assets y se carga con loadDataWithBaseURL, que le da
    // a la página un origen https; el iframe de YouTube envía entonces un
    // Referer válido.
    //
    // El origen debe identificar A NUESTRA APP, no a YouTube: con
    // "https://www.youtube.com" el reproductor respondía error 152-4. El formato
    // recomendado por YouTube para apps es "https://<applicationId>".
    // Si algún día vuelve a fallar, esta función es lo único que hay que tocar
    // (p. ej. devolver "https://localhost/").
    private String origenBase() {
        return "https://" + getPackageName();
    }

    /** Lee un archivo de assets/ completo como texto UTF-8. */
    private String leerAsset(String nombre) throws IOException {
        try (InputStream in = getAssets().open(nombre);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }

    /**
     * true solo entre iniciarExamen() y terminarExamen() (o hasta que se anule).
     * Es volatile porque se lee desde varios hilos (WebView y principal).
     */
    private volatile boolean examenActivo = false;

    // ------------------------------------------------------------------
    // Ciclo de vida
    // ------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // FLAG_SECURE: Android bloquea capturas y grabación de pantalla, y la
        // app aparece en negro en la vista de Recientes.
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE);
        // Evita que la pantalla se apague sola a mitad del examen.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        webView = new WebView(this);
        // Rediseño (24/dic/2026): la barra de estado y la de navegación del color de fondo de la app
        // (#F2F4F8) con íconos oscuros, para que la app no se vea "cortada" arriba y abajo.
        int fondo = 0xFFF2F4F8;
        webView.setBackgroundColor(fondo);
        getWindow().setStatusBarColor(fondo);
        int banderas = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getWindow().setNavigationBarColor(fondo);
            banderas |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        getWindow().getDecorView().setSystemUiVisibility(banderas);
        setContentView(webView);

        WebSettings ajustes = webView.getSettings();
        ajustes.setJavaScriptEnabled(true);   // index.html es JS; necesario
        ajustes.setAllowFileAccess(false);    // cerrado a propósito...
        ajustes.setAllowContentAccess(false);
        // El reproductor embebido de YouTube usa almacenamiento DOM; sin esto puede
        // negarse a iniciar. No da acceso a archivos ni a otras páginas.
        ajustes.setDomStorageEnabled(true);
        // ...file:///android_asset/ NO depende de setAllowFileAccess, por eso
        // el loadUrl() de respaldo de abajo sigue funcionando.

        // Sin menú de copiar/pegar por pulsación larga.
        webView.setLongClickable(false);
        webView.setOnLongClickListener(v -> true);

        // El alumno no puede navegar a ningún otro sitio desde la app.
        // OJO: esto NO afecta al iframe de YouTube que index.html embebe como
        // contexto de una pregunta: un iframe no pasa por este método.
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true;
            }
        });

        // Expone la clase Puente al JS como window.Android.
        webView.addJavascriptInterface(new Puente(), "Android");
        // Se carga con origen https propio (ver origenBase()). Si por algo no se pudo
        // leer el asset, se cae al método anterior para que la app al menos abra
        // (sin videos).
        try {
            webView.loadDataWithBaseURL(origenBase(), leerAsset("index.html"), "text/html", "UTF-8", null);
        } catch (IOException e) {
            webView.loadUrl("file:///android_asset/index.html");
        }
    }

    /**
     * Métodos que index.html puede llamar como Android.iniciarExamen(), etc.
     * Todos llegan en un hilo del WebView, así que el estado se toca dentro de
     * runOnUiThread (hilo principal).
     */
    public class Puente {

        /** El alumno pulsó "Comenzar examen": comienza la vigilancia. */
        @JavascriptInterface
        public void iniciarExamen() {
            runOnUiThread(() -> examenActivo = true);
        }

        /** El alumno terminó el examen: termina la vigilancia (para poder mostrar el resultado). */
        @JavascriptInterface
        public void terminarExamen() {
            runOnUiThread(() -> examenActivo = false);
        }

        /**
         * Firma de una llamada al servidor: HMAC-SHA256 (hex en minúsculas) de
         * "accion|matricula|materiaId|ts" con BuildConfig.FIRMA_SECRETO. Es EXACTAMENTE lo que
         * verifica _verificar_firma en Supabase. Devuelve "" si algo falla (el servidor la
         * rechazará con "Firma requerida"). No toca estado: puede correr en el hilo del WebView.
         */
        /** PRISMAL MESH: número de versión del APK (versionCode), para mostrarlo en pantalla. */
        @JavascriptInterface
        public int versionApp() { return BuildConfig.VERSION_CODE; }

        @JavascriptInterface
        public String firmar(String accion, String matricula, String materiaId, String ts) {
            try {
                // PRISMAL MESH: la versión del APK entra en el HMAC y viaja como prefijo
                // ("<versión>.<hex>"). El servidor rechaza versiones menores a config.version_minima.
                int version = BuildConfig.VERSION_CODE;
                String mensaje = accion + "|" + matricula + "|" + materiaId + "|" + ts + "|" + version;
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(BuildConfig.FIRMA_SECRETO.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
                byte[] h = mac.doFinal(mensaje.getBytes(StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                for (byte b : h) sb.append(String.format("%02x", b));
                return version + "." + sb.toString();
            } catch (Exception e) {
                return "";
            }
        }

        /** Botón "Salir" de la pantalla final: cierra la app y la quita de Recientes. */
        @JavascriptInterface
        public void salir() { runOnUiThread(() -> finishAndRemoveTask()); }
    }

    /**
     * Pierde el foco (notificación desplegada, ventana flotante, panel de
     * ajustes rápidos, etc.) durante el examen: se anula.
     */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus && examenActivo) anularExamen();
    }

    /** Va a Inicio, Recientes o cambia de app durante el examen: se anula. */
    @Override
    protected void onPause() {
        super.onPause();
        if (examenActivo) anularExamen();
    }

    /**
     * Durante el examen el botón Atrás no hace nada. Fuera de él (24/dic/2026) primero le pregunta a la página:
     * window.atras() regresa a la pantalla anterior y devuelve true; si devuelve false (acceso, inicio, resultado)
     * o la página no responde, se comporta como antes y cierra la app.
     */
    @Override
    public void onBackPressed() {
        if (examenActivo) return;
        if (webView == null) { super.onBackPressed(); return; }
        webView.evaluateJavascript(
                "(function(){try{return window.atras?window.atras()===true:false}catch(e){return false}})()",
                valor -> {
                    if (!examenActivo && !"true".equals(valor)) MainActivity.super.onBackPressed();
                });
    }

    /**
     * Anula el examen cerrando la app por completo (y quitándola de Recientes).
     * No guarda nada: al abrirla de nuevo se empieza de cero. Cualquier regla
     * nueva anti-trampa debería terminar llamando a este método.
     */
    private void anularExamen() {
        examenActivo = false;
        finishAndRemoveTask();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) webView.destroy();
        super.onDestroy();
    }
}
