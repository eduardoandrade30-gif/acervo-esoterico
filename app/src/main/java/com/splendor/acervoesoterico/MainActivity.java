package com.splendor.acervoesoterico;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Acervo Esotérico v1.4.0 — sem Google Cloud, sem login, sem cartão.
// Renan escolhe os PDFs pelo seletor de arquivos do Android (dá para abrir
// o aplicativo do Drive dentro do seletor, entrar na pasta livros e marcar
// vários de uma vez). O aplicativo guarda só a permissão persistente de
// leitura dos arquivos escolhidos, o catálogo leve e as capas em miniatura.
// O PDF NÃO fica no celular por padrão: ao ler, é copiado para cache
// temporário pelo provedor do Drive e apagado ao fechar. Se Renan tocar
// "Guardar no celular", a cópia fica no armazenamento do app e abre direto,
// sem baixar; desmarcando, a cópia é apagada e volta a ler pelo Drive.
public class MainActivity extends Activity {
    static final int BG = 0xFF120A18, CARD = 0xFF20142E, GOLD = 0xFFD4AF37,
            TEXT = 0xFFF3EAD8, MUTED = 0xFFB9A8C9;
    static final int REQ_PICK_PDFS = 11;

    final ExecutorService ex = Executors.newSingleThreadExecutor();
    final Handler ui = new Handler(Looper.getMainLooper());
    LinearLayout list;
    TextView status;
    EditText search;
    Spinner cats;
    String updateUrl = "";

    static class Book {
        String uri, name, title, cat;
        long size;
        int page, pageCount;
        Book(String uri, String name, long size) {
            this.uri = uri; this.name = name; this.size = size;
            this.title = name.replaceAll("(?i)\\.pdf$", "").replace('_', ' ').trim();
            this.cat = categorize(title);
        }
        String id() { return Integer.toHexString(uri.hashCode()); }
    }
    final List<Book> books = new ArrayList<>();

    static String categorize(String t) {
        String s = t.toLowerCase();
        if (s.contains("goet") || s.contains("goét") || s.contains("lemegeton") || s.contains("ars ")) return "Goétia";
        if (s.contains("tarot") || s.contains("lenormand") || s.contains("baralho")) return "Tarot e Baralho";
        if (s.contains("wicca") || s.contains("bruxa") || s.contains("feiti")) return "Bruxaria e Wicca";
        if (s.contains("xaman")) return "Xamanismo";
        if (s.contains("cipriano")) return "São Cipriano";
        if (s.contains("sombra")) return "Livro das Sombras";
        return "Esoterismo";
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        loadConfig();
        buildUi();
        loadCatalog();
        checkUpdate();
        if (books.isEmpty())
            status.setText("Toque em Adicionar livros, abra o Drive no seletor, entre na pasta Livros e marque os PDFs. Sem login e sem cartão: os livros continuam no Drive.");
        else
            status.setText(books.size() + " livro(s) no acervo. " + savedSummary());
    }

    void loadConfig() {
        try {
            JSONObject o = new JSONObject(readAll(getAssets().open("config.json")));
            updateUrl = o.optString("updateJsonUrl", "");
        } catch (Exception ignored) {}
    }

    String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        return o.toString("UTF-8");
    }

    TextView tv(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color);
        return t;
    }
    Button btn(String s) {
        Button b = new Button(this);
        b.setText(s); b.setTextColor(0xFF1A1025); b.setBackgroundColor(GOLD);
        return b;
    }

    void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(36, 48, 36, 36);
        sv.addView(root);
        root.addView(tv("☾  ACERVO ESOTÉRICO", 26, GOLD));
        root.addView(tv("Seus livros ficam no Drive. Guarde no celular só os que você quiser ler sem baixar.", 15, MUTED));
        status = tv("", 14, TEXT);
        status.setPadding(0, 24, 0, 12);
        root.addView(status);
        Button add = btn("Adicionar livros");
        add.setOnClickListener(v -> pickPdfs());
        root.addView(add);
        search = new EditText(this);
        search.setHint("Buscar livro ou autor");
        search.setTextColor(TEXT); search.setHintTextColor(MUTED);
        search.addTextChangedListener(new TextWatcher() {
            public void afterTextChanged(Editable e) { render(); }
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
        });
        root.addView(search);
        cats = new Spinner(this);
        cats.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int i, long id) { render(); }
            public void onNothingSelected(AdapterView<?> p) {}
        });
        root.addView(cats);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);
        setContentView(sv);
    }

    // ---------- seletor de arquivos do Android (Storage Access Framework) ----------
    void pickPdfs() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/pdf");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_PICK_PDFS);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK_PDFS || res != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++)
                uris.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        int added = 0;
        List<Book> fresh = new ArrayList<>();
        for (Uri uri : uris) {
            try {
                // Permissão persistente: o aplicativo continua podendo ler
                // este arquivo nas próximas aberturas, sem login nenhum.
                getContentResolver().takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            String name = displayName(uri);
            if (name == null) name = "Livro sem nome.pdf";
            boolean exists = false;
            for (Book b : books) if (b.uri.equals(uri.toString())) exists = true;
            if (!exists) {
                Book b = new Book(uri.toString(), name, displaySize(uri));
                books.add(b); fresh.add(b); added++;
            }
        }
        sortBooks(); saveCatalog(); updateCats(); render();
        status.setText(added > 0
                ? added + " livro(s) adicionado(s). Gerando as capas…"
                : "Esses livros já estavam no acervo.");
        if (!fresh.isEmpty()) makeCovers(fresh);
    }

    String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) return c.getString(i);
            }
        } catch (Exception ignored) {}
        return null;
    }

    long displaySize(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.SIZE);
                if (i >= 0 && !c.isNull(i)) return c.getLong(i);
            }
        } catch (Exception ignored) {}
        return 0;
    }

    // ---------- catálogo leve: permissão + nome/categoria, nada de PDF ----------
    File catalogFile() { return new File(getFilesDir(), "catalog-saf.json"); }
    File coverFile(Book b) {
        File d = new File(getCacheDir(), "covers"); d.mkdirs();
        return new File(d, b.id() + ".jpg");
    }

    File savedFile(Book b) {
        File d = new File(getFilesDir(), "books"); d.mkdirs();
        return new File(d, b.id() + ".pdf");
    }
    boolean isSaved(Book b) { return savedFile(b).exists() && savedFile(b).length() > 0; }
    long savedTotal() { long t=0; for (Book b: books) if (isSaved(b)) t += savedFile(b).length(); return t; }
    int savedCount() { int n=0; for (Book b: books) if (isSaved(b)) n++; return n; }
    String savedSummary() {
        int n = savedCount();
        return n == 0 ? "Nenhum livro guardado no celular."
            : n + " livro(s) guardado(s) no celular, ocupando " + sizeLabel(savedTotal()) + ".";
    }
    void refreshStatus() { status.setText(books.size() + " livro(s) no acervo. " + savedSummary()); }

    void loadCatalog() {
        try {
            if (!catalogFile().exists()) { updateCats(); render(); return; }
            JSONArray arr = new JSONArray(readAll(new FileInputStream(catalogFile())));
            books.clear();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Book bk = new Book(o.getString("uri"), o.getString("name"), o.optLong("size", 0));
                bk.page = o.optInt("page", 0); bk.pageCount = o.optInt("pageCount", 0);
                books.add(bk);
            }
            sortBooks(); updateCats(); render();
        } catch (Exception e) { updateCats(); render(); }
    }

    void saveCatalog() {
        try {
            JSONArray arr = new JSONArray();
            for (Book b : books) {
                JSONObject o = new JSONObject();
                o.put("uri", b.uri); o.put("name", b.name); o.put("size", b.size); o.put("page", b.page); o.put("pageCount", b.pageCount);
                arr.put(o);
            }
            FileOutputStream o = new FileOutputStream(catalogFile());
            o.write(arr.toString().getBytes("UTF-8")); o.close();
        } catch (Exception ignored) {}
    }

    void sortBooks() { Collections.sort(books, (a, b) -> a.title.compareToIgnoreCase(b.title)); }

    void updateCats() {
        TreeSet<String> s = new TreeSet<>();
        s.add("Todas as categorias");
        for (Book b : books) s.add(b.cat);
        ArrayAdapter<String> a = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, new ArrayList<>(s));
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        cats.setAdapter(a);
    }

    String sizeLabel(long bytes) {
        if (bytes <= 0) return "";
        if (bytes < 1024 * 1024) return Math.max(1, bytes / 1024) + " KB";
        return String.format("%.1f MB", bytes / 1048576.0);
    }

    void render() {
        if (list == null) return;
        list.removeAllViews();
        String q = search.getText().toString().toLowerCase();
        String c = cats.getSelectedItem() == null ? "" : cats.getSelectedItem().toString();
        int shown = 0;
        for (Book b : books) {
            if (!q.isEmpty() && !b.title.toLowerCase().contains(q)) continue;
            if (!c.startsWith("Todas") && !b.cat.equals(c)) continue;
            shown++;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setBackgroundColor(CARD);
            card.setPadding(20, 20, 20, 20);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 12, 0, 12);
            card.setLayoutParams(lp);
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            File cover = coverFile(b);
            if (cover.exists()) iv.setImageBitmap(BitmapFactory.decodeFile(cover.getPath()));
            else iv.setBackgroundColor(0xFF2B1B40);
            card.addView(iv, new LinearLayout.LayoutParams(150, 210));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(24, 0, 0, 0);
            col.addView(tv(b.title, 18, TEXT));
            col.addView(tv(b.cat + (b.size > 0 ? " · " + sizeLabel(b.size) : ""), 14, GOLD));
            if (isSaved(b)) col.addView(tv("✓ Guardado no celular · " + sizeLabel(savedFile(b).length()), 14, GOLD));
            if (b.pageCount > 0 && b.page > 0) col.addView(tv("Parou na página " + (b.page+1) + " de " + b.pageCount, 14, MUTED));
            Button read = btn(b.page > 0 ? "Continuar lendo · página " + (b.page+1) : (isSaved(b) ? "Ler no app (sem baixar)" : "Ler no app"));
            read.setOnClickListener(v -> openBook(b));
            col.addView(read);
            Button keep = btn(isSaved(b) ? "✓ Guardado no celular — tocar para tirar" : "Guardar no celular");
            if (isSaved(b)) { keep.setBackgroundColor(CARD); keep.setTextColor(GOLD); }
            keep.setOnClickListener(v -> toggleSaved(b));
            col.addView(keep);
            card.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
            card.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                        .setTitle("Tirar do acervo?")
                        .setMessage("\"" + b.title + "\" sai do catálogo. O arquivo continua no seu Drive.")
                        .setPositiveButton("Tirar", (x, y) -> removeBook(b))
                        .setNegativeButton("Cancelar", null).show();
                return true;
            });
            list.addView(card);
        }
        if (shown == 0)
            list.addView(tv(books.isEmpty()
                    ? "Nenhum livro ainda. Toque em Adicionar livros e escolha os PDFs da pasta Livros pelo Drive."
                    : "Nenhum livro encontrado nessa busca.", 16, MUTED));
    }

    void removeBook(Book b) {
        books.remove(b);
        coverFile(b).delete();
        savedFile(b).delete();
        try {
            getContentResolver().releasePersistableUriPermission(
                    Uri.parse(b.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {}
        saveCatalog(); updateCats(); render();
        status.setText("Livro tirado do acervo e do celular. O arquivo continua no Drive.");
    }

    // ---------- guardar no celular, só quando Renan quiser ----------
    void toggleSaved(Book b) {
        if (isSaved(b)) {
            savedFile(b).delete();
            render(); refreshStatus();
            status.setText("\"" + b.title + "\" saiu do celular e volta a ler pelo Drive. " + savedSummary());
            return;
        }
        ProgressDialog pd = ProgressDialog.show(this, "Guardando no celular",
                "Copiando \"" + b.title + "\" do Drive…", true, true);
        ex.execute(() -> {
            try {
                File dest = savedFile(b);
                try (InputStream in = getContentResolver().openInputStream(Uri.parse(b.uri));
                     FileOutputStream o = new FileOutputStream(dest)) {
                    if (in == null) throw new Exception("arquivo não abriu");
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                }
                if (!coverFile(b).exists()) makeCover(dest, coverFile(b));
                ui.post(() -> { pd.dismiss(); render(); refreshStatus(); });
            } catch (Exception e) {
                savedFile(b).delete();
                ui.post(() -> { pd.dismiss(); render();
                    status.setText("Não consegui guardar no celular: " + e.getMessage()); });
            }
        });
    }

    // ---------- capas em miniatura, geradas da primeira página ----------
    void makeCovers(List<Book> fresh) {
        ex.execute(() -> {
            int done = 0;
            for (Book b : fresh) {
                if (coverFile(b).exists()) continue;
                File temp = null;
                try {
                    temp = copyToTemp(b);
                    makeCover(temp, coverFile(b));
                    done++;
                    final int d = done;
                    ui.post(() -> { render(); status.setText("Gerando capas… " + d + " de " + fresh.size()); });
                } catch (Exception ignored) {
                } finally {
                    if (temp != null) temp.delete();
                }
            }
            ui.post(() -> {
                render();
                status.setText(books.size() + " livro(s) no acervo, com capa. Os PDFs continuam só no Drive.");
            });
        });
    }

    // Copia o PDF para cache temporário pelo provedor (Drive ou arquivos).
    // Quem chama apaga o temporário ao terminar: nada fica no celular.
    File copyToTemp(Book b) throws Exception {
        File temp = new File(getCacheDir(), "reading-" + b.id() + ".pdf");
        try (InputStream in = getContentResolver().openInputStream(Uri.parse(b.uri));
             FileOutputStream o = new FileOutputStream(temp)) {
            if (in == null) throw new Exception("arquivo não abriu");
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        }
        return temp;
    }

    void makeCover(File pdf, File cover) {
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer r = new PdfRenderer(fd)) {
            if (r.getPageCount() == 0) return;
            PdfRenderer.Page p = r.openPage(0);
            int w = 300, h = Math.max(1, 300 * p.getHeight() / p.getWidth());
            Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bm.eraseColor(Color.WHITE);
            p.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            p.close();
            try (FileOutputStream o = new FileOutputStream(cover)) {
                bm.compress(Bitmap.CompressFormat.JPEG, 85, o);
            }
        } catch (Exception ignored) {}
    }

    // ---------- leitura sob demanda: cache temporário, apaga ao fechar ----------
    void openBook(Book b) {
        if (isSaved(b)) { showReader(b, savedFile(b), false); return; }
        ProgressDialog pd = ProgressDialog.show(this, "Abrindo livro",
                "Buscando \"" + b.title + "\" só para esta leitura…", true, true);
        ex.execute(() -> {
            try {
                File temp = copyToTemp(b);
                if (!coverFile(b).exists()) makeCover(temp, coverFile(b));
                ui.post(() -> { pd.dismiss(); showReader(b, temp, true); render(); });
            } catch (Exception e) {
                ui.post(() -> {
                    pd.dismiss();
                    status.setText("Não consegui abrir o livro. Se ele saiu do Drive, tire do acervo segurando o cartão. (" + e.getMessage() + ")");
                });
            }
        });
    }

    void showReader(Book b, File temp, boolean deleteOnClose) {
        try {
            ParcelFileDescriptor fd = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY);
            PdfRenderer r = new PdfRenderer(fd);
            int[] page = {Math.min(Math.max(0, b.page), Math.max(0, r.getPageCount()-1))};
            b.pageCount = r.getPageCount();
            LinearLayout lay = new LinearLayout(this);
            lay.setOrientation(LinearLayout.VERTICAL);
            lay.setBackgroundColor(BG);
            lay.addView(tv(b.title, 18, GOLD));
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            lay.addView(iv, new LinearLayout.LayoutParams(-1, 0, 1));
            LinearLayout row = new LinearLayout(this);
            Button prev = btn("◀ Anterior"), next = btn("Próxima ▶");
            TextView pg = tv("", 14, TEXT);
            Runnable show = () -> {
                PdfRenderer.Page p = r.openPage(page[0]);
                int w = 1080, h = Math.max(1, 1080 * p.getHeight() / p.getWidth());
                Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bm.eraseColor(Color.WHITE);
                p.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                p.close();
                iv.setImageBitmap(bm);
                pg.setText("Página " + (page[0] + 1) + " de " + r.getPageCount());
                b.page = page[0]; b.pageCount = r.getPageCount(); saveCatalog();
            };
            prev.setOnClickListener(v -> { if (page[0] > 0) { page[0]--; show.run(); } });
            next.setOnClickListener(v -> { if (page[0] < r.getPageCount() - 1) { page[0]++; show.run(); } });
            row.addView(prev, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(pg);
            row.addView(next, new LinearLayout.LayoutParams(0, -2, 1));
            lay.addView(row);
            AlertDialog d = new AlertDialog.Builder(this).setView(lay)
                    .setNegativeButton("Fechar", null).create();
            d.setOnDismissListener(x -> {
                b.page = page[0]; saveCatalog(); render();
                try { r.close(); fd.close(); } catch (Exception ignored) {}
                if (deleteOnClose) temp.delete();
            });
            d.show();
            show.run();
        } catch (Exception e) {
            if (deleteOnClose) temp.delete();
            status.setText("Não consegui abrir o livro: " + e.getMessage());
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        File[] fs = getCacheDir().listFiles();
        if (fs != null) for (File f : fs)
            if (f.getName().startsWith("reading-")) f.delete();
    }

    // ---------- auto-atualização pelo GitHub ----------
    String httpGet(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        int code = c.getResponseCode();
        InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        String s = in == null ? "" : readAll(in);
        if (code >= 400) throw new Exception(code + " " + s);
        return s;
    }

    void checkUpdate() {
        if (updateUrl.isEmpty()) return;
        ex.execute(() -> {
            try {
                JSONObject o = new JSONObject(httpGet(updateUrl));
                int vc = o.optInt("versionCode", 1);
                int cur = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
                if (vc > cur) {
                    String apk = o.optString("apkUrl", "");
                    ui.post(() -> new AlertDialog.Builder(this)
                            .setTitle("Atualização disponível")
                            .setMessage("Nova versão do Acervo Esotérico: " + o.optString("versionName", ""))
                            .setPositiveButton("Baixar e instalar", (x, y) -> downloadApk(apk))
                            .setNegativeButton("Depois", null).show());
                }
            } catch (Exception ignored) {}
        });
    }

    void downloadApk(String url) {
        status.setText("Baixando atualização…");
        ex.execute(() -> {
            try {
                File out = new File(getExternalFilesDir(null), "acervo-update.apk");
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                try (InputStream in = c.getInputStream(); FileOutputStream o = new FileOutputStream(out)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                }
                Uri uri = Uri.parse("content://com.splendor.acervoesoterico.apkprovider/" + out.getName());
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                ui.post(() -> startActivity(i));
            } catch (Exception e) {
                ui.post(() -> status.setText("Atualização falhou: " + e.getMessage()));
            }
        });
    }
}
