package id.baca.penerjemah;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.*;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.*;
import com.google.android.gms.tasks.*;
import com.google.mlkit.nl.translate.*;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.*;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.util.*;

public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Button mulai = new Button(this);
        mulai.setText("Mulai penerjemah");
        mulai.setOnClickListener(v -> {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
                return;
            }
            MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
            startActivityForResult(m.createScreenCaptureIntent(), 1);
        });
        setContentView(mulai);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK) return;
        startForegroundService(new Intent(this, Svc.class)
                .putExtra("res", res).putExtra("data", data));
        moveTaskToBack(true);
    }

    public static class Svc extends Service {
        private final Handler h = new Handler(Looper.getMainLooper());
        private WindowManager wm;
        private MediaProjection mp;
        private VirtualDisplay vd;
        private Button tombol;
        private View panel;
        private Translator tr;

        @Override public IBinder onBind(Intent i) { return null; }

        @Override public int onStartCommand(Intent i, int flags, int id) {
            if (i == null || mp != null) return START_NOT_STICKY;
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel("t", "Penerjemah", NotificationManager.IMPORTANCE_LOW));
            Notification n = new Notification.Builder(this, "t")
                    .setSmallIcon(android.R.drawable.ic_menu_search)
                    .setContentTitle("Penerjemah aktif").build();
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            else startForeground(1, n);

            wm = getSystemService(WindowManager.class);
            mp = getSystemService(MediaProjectionManager.class)
                    .getMediaProjection(i.getIntExtra("res", 0), i.getParcelableExtra("data"));
            mp.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { stopSelf(); }
            }, h);
            DisplayMetrics d = ukuran();
            vd = mp.createVirtualDisplay("layar", d.widthPixels, d.heightPixels, d.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, h);
            tr = Translation.getClient(new TranslatorOptions.Builder()
                    .setSourceLanguage(TranslateLanguage.ENGLISH)
                    .setTargetLanguage(TranslateLanguage.INDONESIAN).build());
            buatTombol();
            return START_NOT_STICKY;
        }

        private DisplayMetrics ukuran() {
            DisplayMetrics d = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(d);
            return d;
        }

        private WindowManager.LayoutParams params(int w, int hg) {
            return new WindowManager.LayoutParams(w, hg,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        }

        private void buatTombol() {
            tombol = new Button(this);
            tombol.setText("ID");
            WindowManager.LayoutParams p = params(180, 180);
            float[] s = new float[4];
            tombol.setOnTouchListener((v, e) -> {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    s[0] = e.getRawX(); s[1] = e.getRawY(); s[2] = p.x; s[3] = p.y;
                } else {
                    float dx = e.getRawX() - s[0], dy = e.getRawY() - s[1];
                    if (Math.hypot(dx, dy) > 20) {
                        p.x = (int) (s[2] + dx); p.y = (int) (s[3] + dy);
                        wm.updateViewLayout(tombol, p);
                    } else if (e.getAction() == MotionEvent.ACTION_UP) {
                        if (e.getEventTime() - e.getDownTime() > 800) stopSelf();
                        else ambil();
                    }
                }
                return true;
            });
            wm.addView(tombol, p);
        }

        private void ambil() {
            tutup();
            tombol.setVisibility(View.INVISIBLE);
            h.postDelayed(() -> {
                DisplayMetrics d = ukuran();
                int w = d.widthPixels, t = d.heightPixels;
                ImageReader r = ImageReader.newInstance(w, t, PixelFormat.RGBA_8888, 2);
                r.setOnImageAvailableListener(x -> {
                    x.setOnImageAvailableListener(null, null);
                    Image img = x.acquireLatestImage();
                    Image.Plane pl = img.getPlanes()[0];
                    Bitmap bm = Bitmap.createBitmap(pl.getRowStride() / pl.getPixelStride(), t,
                            Bitmap.Config.ARGB_8888);
                    bm.copyPixelsFromBuffer(pl.getBuffer());
                    img.close();
                    vd.setSurface(null);
                    x.close();
                    tombol.setVisibility(View.VISIBLE);
                    baca(bm);
                }, h);
                vd.resize(w, t, d.densityDpi);
                vd.setSurface(r.getSurface());
            }, 300);
        }

        private void baca(Bitmap bm) {
            Toast.makeText(this, "Menerjemahkan… (pertama kali unduh model dulu)",
                    Toast.LENGTH_SHORT).show();
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                .process(InputImage.fromBitmap(bm, 0))
                .addOnSuccessListener(hasil -> tr.downloadModelIfNeeded()
                    .addOnSuccessListener(ok -> {
                        List<Task<String>> daftar = new ArrayList<>();
                        for (Text.TextBlock blok : hasil.getTextBlocks())
                            daftar.add(tr.translate(blok.getText().replace('\n', ' ')));
                        Tasks.<String>whenAllSuccess(daftar)
                            .addOnSuccessListener(l -> tampil(String.join("\n\n", l)))
                            .addOnFailureListener(e -> tampil("Gagal: " + e.getMessage()));
                    })
                    .addOnFailureListener(e -> tampil("Gagal unduh model: " + e.getMessage())))
                .addOnFailureListener(e -> tampil("Gagal membaca: " + e.getMessage()));
        }

        private void tampil(String isi) {
            tutup();
            LinearLayout kotak = new LinearLayout(this);
            kotak.setOrientation(LinearLayout.VERTICAL);
            kotak.setBackgroundColor(Color.WHITE);
            Button x = new Button(this);
            x.setText("Tutup");
            x.setOnClickListener(v -> tutup());
            TextView teks = new TextView(this);
            teks.setText(isi.isEmpty() ? "Tidak ada teks terbaca." : isi);
            teks.setTextSize(18);
            teks.setTextColor(Color.BLACK);
            teks.setPadding(32, 32, 32, 32);
            ScrollView sc = new ScrollView(this);
            sc.addView(teks);
            kotak.addView(x);
            kotak.addView(sc);
            panel = kotak;
            WindowManager.LayoutParams p = params(-1, ukuran().heightPixels / 2);
            p.gravity = Gravity.BOTTOM;
            wm.addView(panel, p);
        }

        private void tutup() {
            if (panel != null) wm.removeView(panel);
            panel = null;
        }

        @Override public void onDestroy() {
            tutup();
            if (tombol != null) wm.removeView(tombol);
            if (vd != null) vd.release();
            if (mp != null) mp.stop();
            if (tr != null) tr.close();
        }
    }
}
