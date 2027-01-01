package com.splendor.acervoesoterico;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.hardware.biometrics.BiometricPrompt;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.ToneGenerator;
import android.os.CancellationSignal;
import android.content.SharedPreferences;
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
import android.speech.tts.TextToSpeech;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Acervo Esotérico v1.7.0 — segunda lista: posição exata da rolagem, foco,
// bordas, rolagem automática, timer, som ambiente gerado, diário/sonhos/
// rituais, lua, correspondências, trilha, quiz, cartões, desejos, mais
// relidos, tema por tradição, apresentação, trava do aparelho, privados,
// visitante e relatório mensal. Base v1.6.0: leitor Webtoon como padrão,
// página a página como opção e escolha de página tocando no marcador.
// Sem Google Cloud, sem login, sem cartão: seletor de arquivos do Android
// (Drive dentro do seletor), capinhas leves, guardar no celular opcional,
// progresso salvo, marcadores, anotações, favoritos, fila, status, estrelas,
// etiquetas, estantes, ordenar/filtrar/buscar, histórico, estatísticas,
// meta anual, grade/lista, temas, modos de leitura, zoom, tela acesa,
// voz em português, duplicados, backup/exportar e carta do dia.
public class MainActivity extends Activity {
    static final int REQ_PICK_PDFS = 11, REQ_EXPORT = 12, REQ_IMPORT = 13;
    static final String[] STATUS = {"Quero ler", "Lendo", "Lido", "Abandonado"};
    // temas: 0 ameixa, 1 sépia, 2 preto puro
    int BG = 0xFF120A18, CARD = 0xFF20142E, GOLD = 0xFFD4AF37, TEXT = 0xFFF3EAD8, MUTED = 0xFFB9A8C9;

    final ExecutorService ex = Executors.newSingleThreadExecutor();
    final Handler ui = new Handler(Looper.getMainLooper());
    LinearLayout list;
    TextView status;
    EditText search;
    Spinner cats, statusFilter, sortSpinner;
    String updateUrl = "";
    SharedPreferences prefs;
    TextToSpeech tts;
    boolean ttsReady = false;
    boolean sessionUnlocked = false; // trava/private liberados nesta sessão
    AudioTrack ambientTrack;
    volatile boolean ambientOn = false;
    static final int REQ_CREDENTIAL = 21, REQ_CREDENTIAL_PRIVATE = 22;

    static class Book {
        String uri, name, title, cat, tags = "", shelf = "";
        long size, lastRead = 0, added = System.currentTimeMillis();
        int page, pageCount, status = 0, stars = 0, opens = 0;
        boolean fav = false, queue = false, priv = false;
        JSONArray bookmarks = new JSONArray(); // {page, name}
        JSONObject notes = new JSONObject();   // "page" -> texto
        Book(String uri, String name, long size) {
            this.uri = uri; this.name = name; this.size = size;
            this.title = name.replaceAll("(?i)\\.pdf$", "").replace('_', ' ').trim();
            this.cat = categorize(title);
        }
        String id() { return Integer.toHexString(uri.hashCode()); }
        String starsLabel() {
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 5; i++) s.append(i < stars ? "★" : "☆");
            return s.toString();
        }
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
        prefs = getSharedPreferences("acervo", MODE_PRIVATE);
        applyTheme(prefs.getInt("theme", 0));
        loadConfig();
        buildUi();
        loadCatalog();
        checkUpdate();
        tts = new TextToSpeech(this, st -> {
            if (st == TextToSpeech.SUCCESS) {
                int r = tts.setLanguage(new Locale("pt", "BR"));
                ttsReady = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
            }
        });
        if (books.isEmpty())
            status.setText("Toque em Adicionar livros, abra o Drive no seletor, entre na pasta Livros e marque os PDFs. Sem login e sem cartão.");
        else refreshStatus();
        if (prefs.getBoolean("lock", false) && !prefs.getBoolean("visitor", false)) askCredential(false);
        else remindStoppedBook();
    }

    void applyTheme(int t) {
        if (t == 1) { BG = 0xFF241A10; CARD = 0xFF38281A; GOLD = 0xFFE0B36A; TEXT = 0xFFF7EBD3; MUTED = 0xFFC9B08A; }
        else if (t == 2) { BG = 0xFF000000; CARD = 0xFF141414; GOLD = 0xFFD4AF37; TEXT = 0xFFFFFFFF; MUTED = 0xFFAAAAAA; }
        else { BG = 0xFF120A18; CARD = 0xFF20142E; GOLD = 0xFFD4AF37; TEXT = 0xFFF3EAD8; MUTED = 0xFFB9A8C9; }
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
    Button ghost(String s) {
        Button b = btn(s); b.setBackgroundColor(CARD); b.setTextColor(GOLD);
        return b;
    }
    Spinner spinner(String[] items) {
        Spinner sp = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(a);
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int i, long id) { render(); }
            public void onNothingSelected(AdapterView<?> p) {}
        });
        return sp;
    }

    void buildUi() {
        ScrollView sv = new ScrollView(this);
        int bg = BG;
        if (prefs != null && prefs.getBoolean("moonBg", true)) {
            double age = moonAgeDays(System.currentTimeMillis());
            double illum = 0.5 * (1 - Math.cos(2 * Math.PI * age / 29.53058867));
            int lift = (int) (illum * 22); // lua cheia clareia o grimório um pouco
            bg = Color.rgb(Math.min(255, Color.red(BG) + lift),
                    Math.min(255, Color.green(BG) + lift / 2),
                    Math.min(255, Color.blue(BG) + lift));
        }
        sv.setBackgroundColor(bg);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(36, 48, 36, 36);
        sv.addView(root);
        root.addView(tv("☾  ACERVO ESOTÉRICO", 26, GOLD));
        root.addView(tv(moonLabel() + (prefs.getBoolean("visitor", false) ? "  ·  Modo visitante (sem anotações nem privados)" : ""), 14, MUTED));
        root.addView(tv("Seus livros ficam no Drive. Guarde no celular só os que você quiser ler sem baixar.", 15, MUTED));
        status = tv("", 14, TEXT);
        status.setPadding(0, 24, 0, 12);
        root.addView(status);
        LinearLayout row1 = new LinearLayout(this);
        Button add = btn("Adicionar livros");
        add.setOnClickListener(v -> pickPdfs());
        Button carta = ghost("☾ Carta do dia");
        carta.setOnClickListener(v -> cartaDoDia());
        row1.addView(add, new LinearLayout.LayoutParams(0, -2, 1));
        row1.addView(carta, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(row1);
        LinearLayout row2 = new LinearLayout(this);
        Button stats = ghost("Estatísticas");
        stats.setOnClickListener(v -> showStats());
        Button view = ghost(prefs.getBoolean("grid", false) ? "Ver em lista" : "Ver em grade");
        view.setOnClickListener(v -> {
            prefs.edit().putBoolean("grid", !prefs.getBoolean("grid", false)).apply();
            buildUi(); updateCats(); render(); refreshStatus();
        });
        Button settings = ghost("Ajustes");
        settings.setOnClickListener(v -> showSettings());
        row2.addView(stats, new LinearLayout.LayoutParams(0, -2, 1));
        row2.addView(view, new LinearLayout.LayoutParams(0, -2, 1));
        row2.addView(settings, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(row2);
        LinearLayout rowStudy = new LinearLayout(this);
        Button study = ghost("Estudo");
        study.setOnClickListener(v -> showStudyMenu());
        Button moon = ghost("☾ Lua");
        moon.setOnClickListener(v -> showMoonCalendar());
        Button wish = ghost("Desejos");
        wish.setOnClickListener(v -> showWishlist());
        Button present = ghost("Apresentar");
        present.setOnClickListener(v -> presentationMode(0));
        rowStudy.addView(study, new LinearLayout.LayoutParams(0, -2, 1));
        rowStudy.addView(moon, new LinearLayout.LayoutParams(0, -2, 1));
        rowStudy.addView(wish, new LinearLayout.LayoutParams(0, -2, 1));
        rowStudy.addView(present, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(rowStudy);
        search = new EditText(this);
        search.setHint("Buscar título, autor, etiqueta ou estante");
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
        LinearLayout row3 = new LinearLayout(this);
        statusFilter = spinner(new String[]{"Todos os status", "Quero ler", "Lendo", "Lido", "Abandonado",
                "★ Favoritos", "Fila de leitura", "Guardados no celular"});
        sortSpinner = spinner(new String[]{"Ordenar: título", "Ordenar: última leitura", "Ordenar: páginas",
                "Ordenar: estrelas", "Ordenar: adicionados", "Ordenar: mais relidos"});
        row3.addView(statusFilter, new LinearLayout.LayoutParams(0, -2, 1));
        row3.addView(sortSpinner, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(row3);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        root.addView(list);
        setContentView(sv);
    }

    // ---------- seletor de arquivos (Drive dentro do seletor) ----------
    void pickPdfs() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/pdf");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_PICK_PDFS);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CREDENTIAL || req == REQ_CREDENTIAL_PRIVATE) {
            if (res == RESULT_OK) {
                sessionUnlocked = true;
                render(); refreshStatus(); remindStoppedBook();
                Toast.makeText(this, "Acervo liberado.", Toast.LENGTH_SHORT).show();
            } else if (req == REQ_CREDENTIAL) {
                Toast.makeText(this, "Trava não liberada. O acervo continua fechado.", Toast.LENGTH_LONG).show();
                finish();
            }
            return;
        }
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_EXPORT && data.getData() != null) { writeBackup(data.getData()); return; }
        if (req == REQ_IMPORT && data.getData() != null) { readBackup(data.getData()); return; }
        if (req != REQ_PICK_PDFS) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++)
                uris.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) uris.add(data.getData());
        if (uris.isEmpty()) return;
        int added = 0, dup = 0;
        List<Book> fresh = new ArrayList<>();
        for (Uri uri : uris) {
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            String name = displayName(uri);
            if (name == null) name = "Livro sem nome.pdf";
            long size = displaySize(uri);
            // detectar duplicado: mesmo arquivo, ou mesmo nome+tamanho
            boolean exists = false;
            for (Book b : books)
                if (b.uri.equals(uri.toString()) || (b.name.equalsIgnoreCase(name) && size > 0 && b.size == size))
                    exists = true;
            if (exists) { dup++; continue; }
            Book b = new Book(uri.toString(), name, size);
            books.add(b); fresh.add(b); added++;
        }
        saveCatalog(); updateCats(); render(); refreshStatus();
        if (added > 0) status.setText(added + " livro(s) adicionado(s)" + (dup > 0 ? ", " + dup + " duplicado(s) ignorado(s)" : "") + ". Gerando as capas…");
        else status.setText(dup > 0 ? "Duplicado(s) detectado(s): esses livros já estavam no acervo." : "Nada adicionado.");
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

    // ---------- catálogo ----------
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
    long savedTotal() { long t = 0; for (Book b : books) if (isSaved(b)) t += savedFile(b).length(); return t; }
    int savedCount() { int n = 0; for (Book b : books) if (isSaved(b)) n++; return n; }
    String savedSummary() {
        int n = savedCount();
        return n == 0 ? "Nenhum livro guardado no celular."
            : n + " livro(s) guardado(s) no celular, ocupando " + sizeLabel(savedTotal()) + ".";
    }
    void refreshStatus() {
        if (status != null) status.setText(books.size() + " livro(s) no acervo. " + savedSummary());
    }

    JSONObject bookJson(Book b) throws Exception {
        JSONObject o = new JSONObject();
        o.put("uri", b.uri); o.put("name", b.name); o.put("size", b.size);
        o.put("page", b.page); o.put("pageCount", b.pageCount);
        o.put("status", b.status); o.put("stars", b.stars);
        o.put("fav", b.fav); o.put("queue", b.queue);
        o.put("priv", b.priv); o.put("opens", b.opens);
        o.put("tags", b.tags); o.put("shelf", b.shelf);
        o.put("lastRead", b.lastRead); o.put("added", b.added);
        o.put("bookmarks", b.bookmarks); o.put("notes", b.notes);
        return o;
    }
    Book bookFromJson(JSONObject o) throws Exception {
        Book b = new Book(o.getString("uri"), o.getString("name"), o.optLong("size", 0));
        b.page = o.optInt("page", 0); b.pageCount = o.optInt("pageCount", 0);
        b.status = o.optInt("status", 0); b.stars = o.optInt("stars", 0);
        b.fav = o.optBoolean("fav", false); b.queue = o.optBoolean("queue", false);
        b.priv = o.optBoolean("priv", false); b.opens = o.optInt("opens", 0);
        b.tags = o.optString("tags", ""); b.shelf = o.optString("shelf", "");
        b.lastRead = o.optLong("lastRead", 0); b.added = o.optLong("added", System.currentTimeMillis());
        b.bookmarks = o.optJSONArray("bookmarks"); if (b.bookmarks == null) b.bookmarks = new JSONArray();
        b.notes = o.optJSONObject("notes"); if (b.notes == null) b.notes = new JSONObject();
        return b;
    }

    void loadCatalog() {
        try {
            if (!catalogFile().exists()) { updateCats(); render(); return; }
            JSONArray arr = new JSONArray(readAll(new FileInputStream(catalogFile())));
            books.clear();
            for (int i = 0; i < arr.length(); i++) books.add(bookFromJson(arr.getJSONObject(i)));
            updateCats(); render();
        } catch (Exception e) { updateCats(); render(); }
    }

    void saveCatalog() {
        try {
            JSONArray arr = new JSONArray();
            for (Book b : books) arr.put(bookJson(b));
            FileOutputStream o = new FileOutputStream(catalogFile());
            o.write(arr.toString().getBytes("UTF-8")); o.close();
        } catch (Exception ignored) {}
    }

    void updateCats() {
        if (cats == null) return;
        TreeSet<String> s = new TreeSet<>();
        s.add("Todas as categorias e estantes");
        for (Book b : books) {
            s.add(b.cat);
            if (!b.shelf.isEmpty()) s.add("Estante: " + b.shelf);
        }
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

    List<Book> visibleBooks() {
        String q = search == null ? "" : search.getText().toString().toLowerCase();
        String c = cats == null || cats.getSelectedItem() == null ? "" : cats.getSelectedItem().toString();
        int sf = statusFilter == null ? 0 : statusFilter.getSelectedItemPosition();
        List<Book> out = new ArrayList<>();
        for (Book b : books) {
            if (b.priv && (!sessionUnlocked || prefs.getBoolean("visitor", false))) continue;
            if (!q.isEmpty() && !(b.title.toLowerCase().contains(q) || b.tags.toLowerCase().contains(q)
                    || b.shelf.toLowerCase().contains(q) || b.cat.toLowerCase().contains(q))) continue;
            if (c.startsWith("Estante: ")) { if (!b.shelf.equals(c.substring(9))) continue; }
            else if (!c.startsWith("Todas") && !b.cat.equals(c)) continue;
            if (sf >= 1 && sf <= 4 && b.status != sf - 1) continue;
            if (sf == 5 && !b.fav) continue;
            if (sf == 6 && !b.queue) continue;
            if (sf == 7 && !isSaved(b)) continue;
            out.add(b);
        }
        int sort = sortSpinner == null ? 0 : sortSpinner.getSelectedItemPosition();
        Collections.sort(out, (a, b) -> {
            switch (sort) {
                case 1: return Long.compare(b.lastRead, a.lastRead);
                case 2: return Integer.compare(b.pageCount, a.pageCount);
                case 3: return Integer.compare(b.stars, a.stars);
                case 4: return Long.compare(b.added, a.added);
                case 5: return Integer.compare(b.opens, a.opens);
                default: return a.title.compareToIgnoreCase(b.title);
            }
        });
        return out;
    }

    void render() {
        if (list == null) return;
        list.removeAllViews();
        List<Book> vis = visibleBooks();
        if (prefs != null && prefs.getBoolean("grid", false)) renderGrid(vis);
        else for (Book b : vis) list.addView(cardView(b, false));
        if (vis.isEmpty())
            list.addView(tv(books.isEmpty()
                    ? "Nenhum livro ainda. Toque em Adicionar livros e escolha os PDFs da pasta Livros pelo Drive."
                    : "Nenhum livro encontrado nesse filtro.", 16, MUTED));
    }

    void renderGrid(List<Book> vis) {
        GridLayout g = new GridLayout(this);
        g.setColumnCount(3);
        for (Book b : vis) {
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setPadding(8, 12, 8, 12);
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            File cover = coverFile(b);
            if (cover.exists()) iv.setImageBitmap(BitmapFactory.decodeFile(cover.getPath()));
            else iv.setBackgroundColor(CARD);
            cell.addView(iv, new LinearLayout.LayoutParams(320, 450));
            TextView t = tv((b.fav ? "★ " : "") + b.title, 13, TEXT);
            t.setMaxLines(2);
            cell.addView(t);
            if (b.pageCount > 0 && b.page > 0)
                cell.addView(tv("pág. " + (b.page + 1) + "/" + b.pageCount, 12, MUTED));
            cell.setOnClickListener(v -> openBook(b));
            cell.setOnLongClickListener(v -> { showDetails(b); return true; });
            g.addView(cell);
        }
        list.addView(g);
    }

    View cardView(Book b, boolean compact) {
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
        col.addView(tv((b.fav ? "★ " : "") + b.title, 18, TEXT));
        String meta = b.cat + (b.size > 0 ? " · " + sizeLabel(b.size) : "") + " · " + STATUS[b.status];
        if (b.stars > 0) meta += " · " + b.starsLabel();
        if (!b.shelf.isEmpty()) meta += " · Estante: " + b.shelf;
        if (b.queue) meta += " · na fila";
        col.addView(tv(meta, 14, accentFor(b.cat)));
        if (b.opens > 1) col.addView(tv("Aberto " + b.opens + " vezes" + (b.priv ? " · privado" : ""), 13, MUTED));
        if (!b.tags.isEmpty()) col.addView(tv("Etiquetas: " + b.tags, 13, MUTED));
        if (isSaved(b)) col.addView(tv("✓ Guardado no celular · " + sizeLabel(savedFile(b).length()), 14, GOLD));
        if (b.pageCount > 0 && b.page > 0) {
            int pct = (int) (100.0 * (b.page + 1) / b.pageCount);
            col.addView(tv("Parou na página " + (b.page + 1) + " de " + b.pageCount + " (" + pct + "%)", 14, MUTED));
        }
        LinearLayout row = new LinearLayout(this);
        Button read = btn(b.page > 0 ? "Continuar lendo · pág. " + (b.page + 1) : "Ler no app");
        read.setOnClickListener(v -> openBook(b));
        Button fav = ghost(b.fav ? "★" : "☆");
        fav.setOnClickListener(v -> { b.fav = !b.fav; saveCatalog(); render(); });
        Button det = ghost("Detalhes");
        det.setOnClickListener(v -> showDetails(b));
        row.addView(read, new LinearLayout.LayoutParams(0, -2, 2));
        if (!prefs.getBoolean("visitor", false)) {
            row.addView(fav, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(det, new LinearLayout.LayoutParams(0, -2, 1));
        }
        col.addView(row);
        if (!prefs.getBoolean("visitor", false)) {
            Button keep = btn(isSaved(b) ? "✓ Guardado no celular — tocar para tirar" : "Guardar no celular");
            if (isSaved(b)) { keep.setBackgroundColor(CARD); keep.setTextColor(GOLD); }
            keep.setOnClickListener(v -> toggleSaved(b));
            col.addView(keep);
        }
        card.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        card.setOnLongClickListener(v -> { showDetails(b); return true; });
        return card;
    }

    // ---------- detalhes: status, estrelas, etiquetas, estante, fila ----------
    void showDetails(Book b) {
        ScrollView sv = new ScrollView(this);
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding(40, 30, 40, 30);
        lay.setBackgroundColor(BG);
        sv.addView(lay);
        lay.addView(tv(b.title, 20, GOLD));
        lay.addView(tv(b.cat + (b.pageCount > 0 ? " · " + b.pageCount + " páginas" : "")
                + (b.size > 0 ? " · " + sizeLabel(b.size) : ""), 14, MUTED));
        // status
        lay.addView(tv("Status", 15, TEXT));
        Spinner st = new Spinner(this);
        ArrayAdapter<String> sa = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, STATUS);
        sa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        st.setAdapter(sa); st.setSelection(b.status);
        lay.addView(st);
        // estrelas
        lay.addView(tv("Avaliação", 15, TEXT));
        final int[] stars = {b.stars};
        TextView starTv = tv(b.starsLabel(), 28, GOLD);
        LinearLayout starRow = new LinearLayout(this);
        for (int i = 1; i <= 5; i++) {
            final int v = i;
            Button sb = ghost(String.valueOf(i));
            sb.setOnClickListener(x -> { stars[0] = v; Book tmp = new Book(b.uri, b.name, b.size); tmp.stars = v; starTv.setText(tmp.starsLabel()); });
            starRow.addView(sb, new LinearLayout.LayoutParams(0, -2, 1));
        }
        lay.addView(starTv); lay.addView(starRow);
        // etiquetas e estante
        lay.addView(tv("Etiquetas (separadas por vírgula)", 15, TEXT));
        EditText tags = new EditText(this); tags.setText(b.tags); tags.setTextColor(TEXT);
        lay.addView(tags);
        lay.addView(tv("Estante", 15, TEXT));
        EditText shelf = new EditText(this); shelf.setText(b.shelf); shelf.setTextColor(TEXT);
        shelf.setHint("Ex.: Goétia, Tarô, Wicca");
        lay.addView(shelf);
        final boolean[] fav = {b.fav}, queue = {b.queue}, priv = {b.priv};
        Button favB = ghost(b.fav ? "★ Favorito — tocar para tirar" : "☆ Marcar favorito");
        favB.setOnClickListener(v -> { fav[0] = !fav[0]; favB.setText(fav[0] ? "★ Favorito — tocar para tirar" : "☆ Marcar favorito"); });
        lay.addView(favB);
        Button qB = ghost(b.queue ? "Na fila de leitura — tocar para tirar" : "Adicionar à fila de leitura");
        qB.setOnClickListener(v -> { queue[0] = !queue[0]; qB.setText(queue[0] ? "Na fila de leitura — tocar para tirar" : "Adicionar à fila de leitura"); });
        lay.addView(qB);
        Button privB = ghost(b.priv ? "🔒 Livro privado — tocar para mostrar" : "🔓 Tornar livro privado");
        privB.setOnClickListener(v -> { priv[0] = !priv[0]; privB.setText(priv[0] ? "🔒 Livro privado — tocar para mostrar" : "🔓 Tornar livro privado"); });
        lay.addView(privB);
        // marcadores e anotações
        if (b.bookmarks.length() > 0) {
            lay.addView(tv("Marcadores", 15, TEXT));
            for (int i = 0; i < b.bookmarks.length(); i++) {
                JSONObject m = b.bookmarks.optJSONObject(i);
                if (m == null) continue;
                final int pg = m.optInt("page", 0);
                Button mb = ghost("🔖 pág. " + (pg + 1) + " — " + m.optString("name", ""));
                mb.setOnClickListener(v -> { b.page = pg; saveCatalog(); openBook(b); });
                lay.addView(mb);
            }
        }
        if (b.notes.length() > 0) {
            lay.addView(tv("Anotações", 15, TEXT));
            JSONArray keys = b.notes.names();
            if (keys != null) for (int i = 0; i < keys.length(); i++) {
                String k = keys.optString(i);
                lay.addView(tv("pág. " + (Integer.parseInt(k) + 1) + ": " + b.notes.optString(k), 14, MUTED));
            }
        }
        Button remove = ghost("Tirar do acervo");
        lay.addView(remove);
        AlertDialog d = new AlertDialog.Builder(this).setView(sv)
                .setPositiveButton("Salvar", (x, y) -> {
                    b.status = st.getSelectedItemPosition();
                    b.stars = stars[0]; b.fav = fav[0]; b.queue = queue[0]; b.priv = priv[0];
                    b.tags = tags.getText().toString().trim();
                    b.shelf = shelf.getText().toString().trim();
                    saveCatalog(); updateCats(); render();
                })
                .setNegativeButton("Cancelar", null).create();
        remove.setOnClickListener(v -> {
            d.dismiss();
            new AlertDialog.Builder(this).setTitle("Tirar do acervo?")
                    .setMessage("\"" + b.title + "\" sai do catálogo. O arquivo continua no seu Drive.")
                    .setPositiveButton("Tirar", (x, y) -> removeBook(b))
                    .setNegativeButton("Cancelar", null).show();
        });
        d.show();
    }

    void removeBook(Book b) {
        books.remove(b);
        coverFile(b).delete();
        savedFile(b).delete();
        try {
            getContentResolver().releasePersistableUriPermission(Uri.parse(b.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {}
        saveCatalog(); updateCats(); render(); refreshStatus();
    }

    // ---------- guardar no celular ----------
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
                ui.post(() -> { pd.dismiss(); render(); status.setText("Não consegui guardar no celular: " + e.getMessage()); });
            }
        });
    }

    // ---------- capas ----------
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
                    final int dd = done;
                    ui.post(() -> { render(); status.setText("Gerando capas… " + dd + " de " + fresh.size()); });
                } catch (Exception ignored) {
                } finally { if (temp != null) temp.delete(); }
            }
            ui.post(() -> { render(); refreshStatus(); });
        });
    }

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

    // ---------- histórico, estatísticas, meta, carta do dia ----------
    void logHistory(Book b) {
        try {
            String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            Set<String> days = new HashSet<>(prefs.getStringSet("readDays", new HashSet<>()));
            days.add(day);
            String hist = prefs.getString("history", "");
            String line = day + " · " + b.title + " · pág. " + (b.page + 1);
            if (!hist.startsWith(line)) hist = line + "\n" + hist;
            if (hist.length() > 4000) hist = hist.substring(0, 4000);
            prefs.edit().putStringSet("readDays", days).putString("history", hist).apply();
        } catch (Exception ignored) {}
    }

    int streak() {
        Set<String> days = prefs.getStringSet("readDays", new HashSet<>());
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        Calendar c = Calendar.getInstance();
        if (!days.contains(f.format(c.getTime()))) c.add(Calendar.DAY_OF_YEAR, -1);
        int n = 0;
        while (days.contains(f.format(c.getTime()))) { n++; c.add(Calendar.DAY_OF_YEAR, -1); }
        return n;
    }

    void showStats() {
        int read = 0, reading = 0, pages = 0, favs = 0;
        for (Book b : books) {
            if (b.status == 2) read++;
            if (b.status == 1) reading++;
            if (b.fav) favs++;
            pages += Math.max(0, b.page);
        }
        int goal = prefs.getInt("goal", 12);
        StringBuilder s = new StringBuilder();
        s.append("Livros no acervo: ").append(books.size()).append("\n");
        s.append("Lidos: ").append(read).append(" · Lendo: ").append(reading).append(" · Favoritos: ").append(favs).append("\n");
        s.append("Páginas avançadas: ").append(pages).append("\n");
        s.append("Sequência de dias lendo: ").append(streak()).append("\n");
        s.append("Meta do ano: ").append(read).append(" de ").append(goal).append(" livros");
        if (goal > 0) s.append(" (").append(Math.min(100, read * 100 / goal)).append("%)");
        s.append("\n").append(savedSummary());
        s.append("\nTempo de leitura no mês: ").append(monthMinutes()).append(" min");
        List<Book> top = new ArrayList<>(books);
        Collections.sort(top, (a, b) -> Integer.compare(b.opens, a.opens));
        if (!top.isEmpty() && top.get(0).opens > 0) {
            s.append("\n\nMais relidos:");
            for (int i = 0; i < Math.min(5, top.size()) && top.get(i).opens > 0; i++)
                s.append("\n").append(i + 1).append(". ").append(top.get(i).title)
                 .append(" (").append(top.get(i).opens).append(" aberturas)");
        }
        String hist = prefs.getString("history", "");
        if (!hist.isEmpty()) s.append("\n\nHistórico recente:\n").append(hist);
        EditText goalIn = new EditText(this);
        goalIn.setHint("Meta de livros no ano (ex.: 12)");
        goalIn.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        goalIn.setText(String.valueOf(goal));
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding(40, 30, 40, 30);
        lay.addView(tv(s.toString(), 15, TEXT));
        lay.addView(tv("Meta anual", 15, GOLD));
        lay.addView(goalIn);
        new AlertDialog.Builder(this).setTitle("Estatísticas de leitura").setView(lay)
                .setPositiveButton("Salvar meta", (x, y) -> {
                    try { prefs.edit().putInt("goal", Math.max(1, Integer.parseInt(goalIn.getText().toString()))).apply(); }
                    catch (Exception ignored) {}
                })
                .setNegativeButton("Fechar", null).show();
    }

    void cartaDoDia() {
        if (books.isEmpty()) { Toast.makeText(this, "Adicione livros primeiro.", Toast.LENGTH_SHORT).show(); return; }
        String day = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
        Random r = new Random(Long.parseLong(day));
        Book b = books.get(r.nextInt(books.size()));
        int pg = b.pageCount > 0 ? r.nextInt(b.pageCount) : 0;
        new AlertDialog.Builder(this).setTitle("☾ Carta do dia")
                .setMessage("Hoje o acervo aponta para:\n\n\"" + b.title + "\"\n"
                        + (b.pageCount > 0 ? "Abra na página " + (pg + 1) + " de " + b.pageCount + "." : "Abra e deixe o livro escolher a página."))
                .setPositiveButton("Abrir nessa página", (x, y) -> { if (b.pageCount > 0) { b.page = pg; saveCatalog(); } openBook(b); })
                .setNegativeButton("Depois", null).show();
    }

    // ---------- ajustes: tema, leitura, backup ----------
    void showSettings() {
        String[] items = {
            "Tema: ameixa (grimório)", "Tema: sépia", "Tema: preto puro",
            "Modo de leitura: Webtoon (rolagem contínua)", "Modo de leitura: página a página",
            prefs.getBoolean("keepScreen", false) ? "Tela acesa ao ler: ligado" : "Tela acesa ao ler: desligado",
            prefs.getBoolean("lock", false) ? "🔒 Trava ao abrir: ligada" : "🔓 Trava ao abrir (digital/senha do aparelho): desligada",
            sessionUnlocked ? "Livros privados: visíveis nesta sessão" : "Mostrar livros privados (pede digital/senha)",
            prefs.getBoolean("visitor", false) ? "Modo visitante: ligado — tocar para sair" : "Modo visitante: desligado",
            prefs.getBoolean("moonBg", true) ? "Fundo muda com a lua: ligado" : "Fundo muda com a lua: desligado",
            "Relatório mensal de leitura (compartilhar)",
            "Exportar backup do catálogo", "Importar backup do catálogo",
            "Compartilhar lista de livros"
        };
        new AlertDialog.Builder(this).setTitle("Ajustes").setItems(items, (d, w) -> {
            if (w <= 2) {
                prefs.edit().putInt("theme", w).apply();
                applyTheme(w); buildUi(); updateCats(); render(); refreshStatus();
            } else if (w == 3) prefs.edit().putBoolean("webtoon", true).apply();
            else if (w == 4) prefs.edit().putBoolean("webtoon", false).apply();
            else if (w == 5) {
                prefs.edit().putBoolean("keepScreen", !prefs.getBoolean("keepScreen", false)).apply();
                Toast.makeText(this, "Tela acesa ao ler: " + (prefs.getBoolean("keepScreen", false) ? "ligado" : "desligado"), Toast.LENGTH_SHORT).show();
            } else if (w == 6) {
                boolean on = !prefs.getBoolean("lock", false);
                prefs.edit().putBoolean("lock", on).apply();
                Toast.makeText(this, on
                    ? "Trava ligada: ao abrir, pede a digital ou a senha do aparelho."
                    : "Trava desligada.", Toast.LENGTH_LONG).show();
            } else if (w == 7) {
                if (sessionUnlocked) { sessionUnlocked = false; render(); }
                else askCredential(true);
            } else if (w == 8) {
                boolean on = !prefs.getBoolean("visitor", false);
                prefs.edit().putBoolean("visitor", on).apply();
                if (on) sessionUnlocked = false;
                buildUi(); updateCats(); render(); refreshStatus();
                Toast.makeText(this, on
                    ? "Modo visitante: sem anotações, sem privados, sem editar."
                    : "Modo visitante desligado.", Toast.LENGTH_LONG).show();
            } else if (w == 9) {
                prefs.edit().putBoolean("moonBg", !prefs.getBoolean("moonBg", true)).apply();
                buildUi(); updateCats(); render(); refreshStatus();
            } else if (w == 10) shareMonthlyReport();
            else if (w == 11) {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("application/json");
                i.putExtra(Intent.EXTRA_TITLE, "acervo-esoterico-backup.json");
                startActivityForResult(i, REQ_EXPORT);
            } else if (w == 12) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                startActivityForResult(i, REQ_IMPORT);
            } else if (w == 13) {
                StringBuilder s = new StringBuilder("Acervo Esotérico — meus livros\n\n");
                for (Book b : books) if (!b.priv || sessionUnlocked)
                    s.append("• ").append(b.title).append(" (").append(b.cat).append(")\n");
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, s.toString());
                startActivity(Intent.createChooser(i, "Compartilhar lista"));
            }
        }).show();
    }

    void writeBackup(Uri uri) {
        ex.execute(() -> {
            try {
                JSONArray arr = new JSONArray();
                for (Book b : books) arr.put(bookJson(b));
                JSONObject root = new JSONObject();
                root.put("app", "acervo-esoterico"); root.put("books", arr);
                try (java.io.OutputStream o = getContentResolver().openOutputStream(uri)) {
                    o.write(root.toString(2).getBytes("UTF-8"));
                }
                ui.post(() -> Toast.makeText(this, "Backup exportado com " + books.size() + " livro(s).", Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                ui.post(() -> Toast.makeText(this, "Backup falhou: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    void readBackup(Uri uri) {
        ex.execute(() -> {
            try {
                String txt = readAll(getContentResolver().openInputStream(uri));
                JSONArray arr;
                try { arr = new JSONObject(txt).getJSONArray("books"); }
                catch (Exception e) { arr = new JSONArray(txt); }
                int merged = 0;
                for (int i = 0; i < arr.length(); i++) {
                    Book nb = bookFromJson(arr.getJSONObject(i));
                    Book found = null;
                    for (Book b : books) if (b.uri.equals(nb.uri) || b.name.equalsIgnoreCase(nb.name)) found = b;
                    if (found == null) { books.add(nb); merged++; }
                    else {
                        found.page = Math.max(found.page, nb.page);
                        found.status = nb.status; found.stars = nb.stars;
                        found.fav = nb.fav; found.queue = nb.queue;
                        found.tags = nb.tags; found.shelf = nb.shelf;
                        found.bookmarks = nb.bookmarks; found.notes = nb.notes;
                        merged++;
                    }
                }
                final int mg = merged;
                ui.post(() -> { saveCatalog(); updateCats(); render(); refreshStatus();
                    Toast.makeText(this, "Backup importado: " + mg + " livro(s) mesclado(s).", Toast.LENGTH_LONG).show(); });
            } catch (Exception e) {
                ui.post(() -> Toast.makeText(this, "Importar backup falhou: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    // ---------- leitura ----------
    void openBook(Book b) {
        b.opens++;
        b.lastRead = System.currentTimeMillis();
        if (b.status == 0) b.status = 1;
        logHistory(b);
        saveCatalog();
        if (isSaved(b)) { showReader(b, savedFile(b), false); return; }
        ProgressDialog pd = ProgressDialog.show(this, "Abrindo livro",
                "Buscando \"" + b.title + "\" só para esta leitura…", true, true);
        ex.execute(() -> {
            try {
                File temp = copyToTemp(b);
                if (!coverFile(b).exists()) makeCover(temp, coverFile(b));
                ui.post(() -> { pd.dismiss(); showReader(b, temp, true); render(); });
            } catch (Exception e) {
                ui.post(() -> { pd.dismiss();
                    status.setText("Não consegui abrir o livro. Se ele saiu do Drive, tire do acervo nos Detalhes. (" + e.getMessage() + ")"); });
            }
        });
    }

    Bitmap renderPage(PdfRenderer r, int idx, int width) {
        PdfRenderer.Page p = r.openPage(idx);
        int h = Math.max(1, width * p.getHeight() / p.getWidth());
        Bitmap bm = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888);
        bm.eraseColor(Color.WHITE);
        p.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        p.close();
        return bm;
    }

    void showReader(Book b, File temp, boolean deleteOnClose) {
        try {
            if (prefs.getBoolean("keepScreen", false))
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            ParcelFileDescriptor fd = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY);
            PdfRenderer r = new PdfRenderer(fd);
            final int total = r.getPageCount();
            final int[] page = {Math.min(Math.max(0, b.page), Math.max(0, total - 1))};
            final float[] zoom = {1f};
            // Webtoon (rolagem contínua) é o padrão; página a página é opção.
            final boolean[] webtoon = {prefs.getBoolean("webtoon", true)};
            final boolean[] closed = {false};
            final boolean[] programmatic = {false};
            b.pageCount = total;
            // proporção típica do livro, medida na página de abertura
            final float[] aspect = {1.414f};
            try {
                PdfRenderer.Page p0 = r.openPage(page[0]);
                if (p0.getWidth() > 0) aspect[0] = (float) p0.getHeight() / p0.getWidth();
                p0.close();
            } catch (Exception ignored) {}
            final int screenW = getResources().getDisplayMetrics().widthPixels;
            final ExecutorService renderEx = Executors.newSingleThreadExecutor();
            final List<ImageView> pageViews = new ArrayList<>();
            final Bitmap[] bitmaps = new Bitmap[total];
            final boolean[] requested = new boolean[total];
            final int[] stride = {0}; // altura de uma página + respiro, no modo Webtoon

            LinearLayout lay = new LinearLayout(this);
            lay.setOrientation(LinearLayout.VERTICAL);
            lay.setBackgroundColor(BG);
            LinearLayout titleRow = new LinearLayout(this);
            TextView title = tv(b.title, 18, accentFor(b.cat));
            title.setMaxLines(1);
            Button modeBtn = ghost(webtoon[0] ? "Modo: Webtoon" : "Modo: página");
            titleRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            titleRow.addView(modeBtn);
            lay.addView(titleRow);
            // modo foco: some tudo, fica só a página e esta barrinha para voltar
            TextView focusBar = tv("☾ Foco — tocar para mostrar os controles", 13, MUTED);
            focusBar.setGravity(android.view.Gravity.CENTER);
            focusBar.setPadding(0, 10, 0, 10);
            focusBar.setVisibility(View.GONE);
            lay.addView(focusBar);
            final long readerStart = System.currentTimeMillis();
            final boolean[] autoScroll = {false};
            final Runnable[] autoTask = new Runnable[1];
            ScrollView pageScroll = new ScrollView(this);
            LinearLayout pageCol = new LinearLayout(this);
            pageCol.setOrientation(LinearLayout.VERTICAL);
            pageCol.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            pageScroll.addView(pageCol);
            lay.addView(pageScroll, new LinearLayout.LayoutParams(-1, 0, 1));
            // marcador tocável: abre a escolha de página
            TextView pg = tv("", 15, GOLD);
            pg.setPadding(28, 18, 28, 18);
            pg.setBackgroundColor(CARD);
            pg.setGravity(android.view.Gravity.CENTER);

            Runnable updateLabel = () -> pg.setText("🔖 Página " + (page[0] + 1) + " de " + total + "  ▾");
            Runnable saveProgress = () -> {
                b.page = page[0]; b.pageCount = total;
                if (page[0] >= total - 1) b.status = 2;
                else if (b.status == 0) b.status = 1;
                saveCatalog();
            };

            // renderiza uma página fora da tela principal, só as perto da vista
            java.util.function.IntConsumer requestPage = idx -> {
                if (idx < 0 || idx >= total || bitmaps[idx] != null || requested[idx]) return;
                requested[idx] = true;
                renderEx.execute(() -> {
                    Bitmap bm = null;
                    try {
                        synchronized (r) {
                            if (!closed[0]) {
                                int w = Math.max(320, Math.min(1440, (int) (screenW * Math.min(1f, zoom[0]))));
                                bm = renderPage(r, idx, w);
                            }
                        }
                    } catch (Exception ignored) {}
                    final Bitmap fbm = bm;
                    ui.post(() -> {
                        requested[idx] = false;
                        if (closed[0] || fbm == null) { if (fbm != null) fbm.recycle(); return; }
                        if (idx < pageViews.size() && webtoon[0]) {
                            Bitmap old = bitmaps[idx];
                            bitmaps[idx] = fbm;
                            pageViews.get(idx).setImageBitmap(fbm);
                            if (old != null && old != fbm) old.recycle();
                        } else fbm.recycle();
                    });
                });
            };

            Runnable renderVisible = () -> {
                if (!webtoon[0] || stride[0] <= 0) return;
                int y = pageScroll.getScrollY();
                int vh = pageScroll.getHeight();
                int first = Math.max(0, y / stride[0] - 1);
                int last = Math.min(total - 1, (y + Math.max(vh, stride[0])) / stride[0] + 2);
                for (int i = first; i <= last; i++) requestPage.accept(i);
                // libera páginas longe da vista para não pesar a memória
                for (int i = 0; i < total; i++) {
                    if ((i < first - 3 || i > last + 3) && bitmaps[i] != null) {
                        if (i < pageViews.size()) pageViews.get(i).setImageBitmap(null);
                        bitmaps[i].recycle();
                        bitmaps[i] = null;
                    }
                }
            };

            java.util.function.IntConsumer goToPage = idx -> {
                page[0] = Math.min(Math.max(0, idx), total - 1);
                prefs.edit().putFloat("pos_" + b.id(), 0f).apply();
                updateLabel.run();
                saveProgress.run();
                if (webtoon[0]) {
                    programmatic[0] = true;
                    pageScroll.post(() -> {
                        pageScroll.scrollTo(0, page[0] * stride[0]);
                        renderVisible.run();
                        pageScroll.postDelayed(() -> programmatic[0] = false, 350);
                    });
                }
            };

            Runnable buildContent = () -> {
                for (int i = 0; i < total; i++) {
                    if (bitmaps[i] != null) { bitmaps[i].recycle(); bitmaps[i] = null; }
                    requested[i] = false;
                }
                pageViews.clear();
                pageCol.removeAllViews();
                float effZoom = Math.min(1f, zoom[0]);
                int colW = (int) (screenW * effZoom);
                int pageH = Math.max(200, (int) (colW * aspect[0]));
                if (webtoon[0]) {
                    stride[0] = pageH + 10;
                    for (int i = 0; i < total; i++) {
                        ImageView iv = new ImageView(this);
                        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        iv.setBackgroundColor(0xFF1B1226);
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(colW, pageH);
                        lp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                        lp.setMargins(0, 0, 0, 10);
                        pageCol.addView(iv, lp);
                        pageViews.add(iv);
                    }
                    programmatic[0] = true;
                    final float frac = prefs.getFloat("pos_" + b.id(), 0f);
                    pageScroll.post(() -> {
                        pageScroll.scrollTo(0, page[0] * stride[0] + (int) (frac * stride[0]));
                        renderVisible.run();
                        pageScroll.postDelayed(() -> programmatic[0] = false, 350);
                    });
                } else {
                    stride[0] = 0;
                    ImageView iv = new ImageView(this);
                    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    iv.setBackgroundColor(Color.WHITE);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(colW, pageH);
                    lp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                    pageCol.addView(iv, lp);
                    pageViews.add(iv);
                    final int idx = page[0];
                    renderEx.execute(() -> {
                        Bitmap bm = null;
                        try {
                            synchronized (r) {
                                if (!closed[0]) bm = renderPage(r, idx, Math.max(320, Math.min(1440, colW)));
                            }
                        } catch (Exception ignored) {}
                        final Bitmap fbm = bm;
                        ui.post(() -> {
                            if (closed[0] || fbm == null) { if (fbm != null) fbm.recycle(); return; }
                            if (!webtoon[0] && page[0] == idx && !pageViews.isEmpty()) {
                                Bitmap old = bitmaps[idx];
                                bitmaps[idx] = fbm;
                                pageViews.get(0).setImageBitmap(fbm);
                                if (old != null && old != fbm) old.recycle();
                            } else fbm.recycle();
                        });
                    });
                    pageScroll.post(() -> pageScroll.scrollTo(0, 0));
                }
                updateLabel.run();
                saveProgress.run();
            };

            // rolando no Webtoon, a página atual acompanha e o progresso salva
            pageScroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
                if (!webtoon[0] || stride[0] <= 0) return;
                renderVisible.run();
                if (programmatic[0]) return;
                int vh = pageScroll.getHeight();
                int contentH = pageCol.getHeight();
                int cur;
                if (y + vh >= contentH - 4) cur = total - 1;
                else cur = Math.min(total - 1, Math.max(0, (y + vh / 3) / stride[0]));
                // posição exata: fração dentro da página atual, para retomar na linha
                float frac = (y - cur * stride[0]) / (float) stride[0];
                prefs.edit().putFloat("pos_" + b.id(), Math.max(0f, Math.min(0.99f, frac))).apply();
                if (cur != page[0]) {
                    page[0] = cur;
                    updateLabel.run();
                    saveProgress.run();
                }
            });

            modeBtn.setOnClickListener(v -> {
                webtoon[0] = !webtoon[0];
                prefs.edit().putBoolean("webtoon", webtoon[0]).apply();
                modeBtn.setText(webtoon[0] ? "Modo: Webtoon" : "Modo: página");
                buildContent.run();
            });

            // tocar no marcador: escolher a página por número ou deslizante
            pg.setOnClickListener(v -> {
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(40, 24, 40, 8);
                TextView label = tv("Página " + (page[0] + 1) + " de " + total, 16, TEXT);
                box.addView(label);
                SeekBar seek = new SeekBar(this);
                seek.setMax(Math.max(0, total - 1));
                seek.setProgress(page[0]);
                box.addView(seek);
                EditText num = new EditText(this);
                num.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
                num.setText(String.valueOf(page[0] + 1));
                num.setSelectAllOnFocus(true);
                num.setHint("Número da página (1 a " + total + ")");
                box.addView(num);
                final boolean[] syncing = {false};
                seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                        label.setText("Página " + (p + 1) + " de " + total);
                        if (fromUser && !syncing[0]) {
                            syncing[0] = true;
                            num.setText(String.valueOf(p + 1));
                            syncing[0] = false;
                        }
                    }
                    public void onStartTrackingTouch(SeekBar s) {}
                    public void onStopTrackingTouch(SeekBar s) {}
                });
                num.addTextChangedListener(new TextWatcher() {
                    public void afterTextChanged(Editable e) {
                        if (syncing[0]) return;
                        try {
                            int p = Integer.parseInt(e.toString().trim());
                            if (p >= 1 && p <= total) {
                                syncing[0] = true;
                                seek.setProgress(p - 1);
                                label.setText("Página " + p + " de " + total);
                                syncing[0] = false;
                            }
                        } catch (Exception ignored) {}
                    }
                    public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
                    public void onTextChanged(CharSequence s, int a, int c, int d) {}
                });
                AlertDialog[] holder = new AlertDialog[1];
                if (b.bookmarks.length() > 0) {
                    box.addView(tv("Marcadores", 15, GOLD));
                    for (int i = 0; i < b.bookmarks.length(); i++) {
                        JSONObject m = b.bookmarks.optJSONObject(i);
                        if (m == null) continue;
                        final int mp = m.optInt("page", 0);
                        Button mb = ghost("🔖 pág. " + (mp + 1)
                                + (m.optString("name", "").isEmpty() ? "" : " — " + m.optString("name", "")));
                        mb.setOnClickListener(x -> {
                            if (holder[0] != null) holder[0].dismiss();
                            goToPage.accept(mp);
                            if (!webtoon[0]) buildContent.run();
                        });
                        box.addView(mb);
                    }
                }
                holder[0] = new AlertDialog.Builder(this)
                        .setTitle("Ir para a página")
                        .setView(box)
                        .setPositiveButton("Ir", (x, y) -> {
                            int target = seek.getProgress();
                            try {
                                int p = Integer.parseInt(num.getText().toString().trim());
                                if (p >= 1 && p <= total) target = p - 1;
                            } catch (Exception ignored) {}
                            goToPage.accept(target);
                            if (!webtoon[0]) buildContent.run();
                        })
                        .setNegativeButton("Cancelar", null)
                        .create();
                holder[0].show();
            });

            LinearLayout row = new LinearLayout(this);
            Button prev = btn("◀"), next = btn("▶");
            prev.setOnClickListener(v -> {
                if (page[0] > 0) { goToPage.accept(page[0] - 1); if (!webtoon[0]) buildContent.run(); }
            });
            next.setOnClickListener(v -> {
                if (page[0] < total - 1) { goToPage.accept(page[0] + 1); if (!webtoon[0]) buildContent.run(); }
            });
            row.addView(prev, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(pg, new LinearLayout.LayoutParams(0, -2, 2));
            row.addView(next, new LinearLayout.LayoutParams(0, -2, 1));
            lay.addView(row);
            LinearLayout row2 = new LinearLayout(this);
            Button zoomOut = ghost("Zoom −"), zoomIn = ghost("Zoom +");
            zoomOut.setOnClickListener(v -> { zoom[0] = Math.max(0.6f, zoom[0] - 0.2f); buildContent.run(); });
            zoomIn.setOnClickListener(v -> { zoom[0] = Math.min(1f, zoom[0] + 0.2f); buildContent.run(); });
            Button mark = ghost("🔖 Marcar");
            mark.setOnClickListener(v -> {
                EditText in = new EditText(this);
                in.setHint("Nome do marcador");
                new AlertDialog.Builder(this).setTitle("Marcador na página " + (page[0] + 1)).setView(in)
                        .setPositiveButton("Salvar", (x, y) -> {
                            try {
                                JSONObject m = new JSONObject();
                                m.put("page", page[0]);
                                m.put("name", in.getText().toString().trim());
                                b.bookmarks.put(m); saveCatalog();
                                Toast.makeText(this, "Marcador salvo.", Toast.LENGTH_SHORT).show();
                            } catch (Exception ignored) {}
                        }).setNegativeButton("Cancelar", null).show();
            });
            Button note = ghost("✎ Anotar");
            note.setOnClickListener(v -> {
                EditText in = new EditText(this);
                in.setText(b.notes.optString(String.valueOf(page[0]), ""));
                in.setHint("Sua anotação desta página");
                new AlertDialog.Builder(this).setTitle("Anotação · página " + (page[0] + 1)).setView(in)
                        .setPositiveButton("Salvar", (x, y) -> {
                            try {
                                if (in.getText().toString().trim().isEmpty()) b.notes.remove(String.valueOf(page[0]));
                                else b.notes.put(String.valueOf(page[0]), in.getText().toString().trim());
                                saveCatalog();
                                Toast.makeText(this, "Anotação salva.", Toast.LENGTH_SHORT).show();
                            } catch (Exception ignored) {}
                        }).setNegativeButton("Cancelar", null).show();
            });
            Button speak = ghost("🔊 Ouvir");
            speak.setOnClickListener(v -> {
                if (!ttsReady) { Toast.makeText(this, "Voz em português não disponível neste aparelho.", Toast.LENGTH_LONG).show(); return; }
                String noteTxt = b.notes.optString(String.valueOf(page[0]), "");
                String txt = b.title + ". Página " + (page[0] + 1) + " de " + total + "."
                        + (noteTxt.isEmpty() ? "" : " Sua anotação: " + noteTxt);
                tts.speak(txt, TextToSpeech.QUEUE_FLUSH, null, "acervo");
            });
            row2.addView(zoomOut, new LinearLayout.LayoutParams(0, -2, 1));
            row2.addView(zoomIn, new LinearLayout.LayoutParams(0, -2, 1));
            if (!prefs.getBoolean("visitor", false)) {
                row2.addView(mark, new LinearLayout.LayoutParams(0, -2, 1));
                row2.addView(note, new LinearLayout.LayoutParams(0, -2, 1));
            }
            row2.addView(speak, new LinearLayout.LayoutParams(0, -2, 1));
            lay.addView(row2);
            // linha nova: foco, rolagem automática, timer e som ambiente
            LinearLayout row3 = new LinearLayout(this);
            Button focusBtn = ghost("☾ Foco");
            Runnable setFocus = () -> {
                boolean on = focusBar.getVisibility() == View.GONE;
                titleRow.setVisibility(on ? View.GONE : View.VISIBLE);
                row.setVisibility(on ? View.GONE : View.VISIBLE);
                row2.setVisibility(on ? View.GONE : View.VISIBLE);
                row3.setVisibility(on ? View.GONE : View.VISIBLE);
                focusBar.setVisibility(on ? View.VISIBLE : View.GONE);
            };
            focusBtn.setOnClickListener(v -> setFocus.run());
            focusBar.setOnClickListener(v -> setFocus.run());
            Button autoBtn = ghost("▶ Rolar");
            autoTask[0] = () -> {
                if (!autoScroll[0] || closed[0]) return;
                int speed = prefs.getInt("autoSpeed", 4);
                pageScroll.smoothScrollBy(0, speed * 6);
                ui.postDelayed(autoTask[0], 60);
            };
            autoBtn.setOnClickListener(v -> {
                autoScroll[0] = !autoScroll[0];
                autoBtn.setText(autoScroll[0] ? "⏸ Rolar" : "▶ Rolar");
                if (autoScroll[0]) ui.post(autoTask[0]);
            });
            autoBtn.setOnLongClickListener(v -> {
                SeekBar seek = new SeekBar(this);
                seek.setMax(9); seek.setProgress(prefs.getInt("autoSpeed", 4) - 1);
                new AlertDialog.Builder(this).setTitle("Velocidade da rolagem automática").setView(seek)
                        .setPositiveButton("Salvar", (x, y) -> prefs.edit().putInt("autoSpeed", seek.getProgress() + 1).apply())
                        .setNegativeButton("Cancelar", null).show();
                return true;
            });
            Button timerBtn = ghost("⏱ Timer");
            timerBtn.setOnClickListener(v -> {
                String[] opts = {"5 minutos", "10 minutos", "15 minutos", "25 minutos (pomodoro)", "45 minutos"};
                int[] mins = {5, 10, 15, 25, 45};
                new AlertDialog.Builder(this).setTitle("Timer de leitura — aviso de pausa")
                        .setItems(opts, (dd, w) -> {
                            Toast.makeText(this, "Timer de " + mins[w] + " minutos ligado. Boa leitura.", Toast.LENGTH_SHORT).show();
                            ui.postDelayed(() -> {
                                if (closed[0]) return;
                                try { new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
                                        .startTone(ToneGenerator.TONE_PROP_BEEP, 600); } catch (Exception ignored) {}
                                new AlertDialog.Builder(this).setTitle("⏱ Pausa")
                                        .setMessage("Você leu " + mins[w] + " minutos de \"" + b.title
                                                + "\". Descanse os olhos um pouco — o progresso já está salvo.")
                                        .setPositiveButton("Continuar lendo", null).show();
                            }, mins[w] * 60000L);
                        }).show();
            });
            Button ambientBtn = ghost(ambientOn ? "♪ Som: ligado" : "♪ Som");
            ambientBtn.setOnClickListener(v -> {
                toggleAmbient();
                ambientBtn.setText(ambientOn ? "♪ Som: ligado" : "♪ Som");
            });
            row3.addView(focusBtn, new LinearLayout.LayoutParams(0, -2, 1));
            row3.addView(autoBtn, new LinearLayout.LayoutParams(0, -2, 1));
            row3.addView(timerBtn, new LinearLayout.LayoutParams(0, -2, 1));
            row3.addView(ambientBtn, new LinearLayout.LayoutParams(0, -2, 1));
            lay.addView(row3);
            // toque nas bordas: direita avança uma tela, esquerda volta
            final float[] downAt = new float[2];
            final long[] downTime = {0};
            pageScroll.setOnTouchListener((v, e) -> {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    downAt[0] = e.getX(); downAt[1] = e.getY();
                    downTime[0] = System.currentTimeMillis();
                } else if (e.getAction() == MotionEvent.ACTION_UP
                        && System.currentTimeMillis() - downTime[0] < 300
                        && Math.abs(e.getX() - downAt[0]) < 40
                        && Math.abs(e.getY() - downAt[1]) < 40) {
                    int w = pageScroll.getWidth();
                    int step = Math.max(300, pageScroll.getHeight() - 120);
                    if (e.getX() > w * 0.85f) pageScroll.smoothScrollBy(0, step);
                    else if (e.getX() < w * 0.15f) pageScroll.smoothScrollBy(0, -step);
                }
                return false;
            });
            AlertDialog d = new AlertDialog.Builder(this).setView(lay)
                    .setNegativeButton("Fechar", null).create();
            d.setOnDismissListener(x -> {
                closed[0] = true;
                autoScroll[0] = false;
                stopAmbient();
                addReadingMinutes((System.currentTimeMillis() - readerStart) / 60000);
                saveProgress.run();
                logHistory(b);
                render();
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (tts != null) tts.stop();
                renderEx.shutdownNow();
                // fecha o renderizador depois que a fila de renderização parar
                new Thread(() -> {
                    try { Thread.sleep(300); } catch (Exception ignored) {}
                    synchronized (r) {
                        try { r.close(); fd.close(); } catch (Exception ignored) {}
                    }
                    if (deleteOnClose) temp.delete();
                }).start();
            });
            d.show();
            buildContent.run();
        } catch (Exception e) {
            if (deleteOnClose) temp.delete();
            status.setText("Não consegui abrir o livro: " + e.getMessage());
        }
    }

    // ---------- v1.7.0: lua, tradição, trava, estudo e mais ----------
    int accentFor(String cat) {
        if (cat == null) return GOLD;
        if (cat.contains("Goétia")) return 0xFFE05252;
        if (cat.contains("Wicca") || cat.contains("Bruxaria")) return 0xFF7BC47F;
        if (cat.contains("Tarot")) return 0xFFB388FF;
        if (cat.contains("Xamanismo")) return 0xFF4DB6AC;
        if (cat.contains("Cipriano")) return 0xFFFFB74D;
        if (cat.contains("Sombras")) return 0xFF90A4AE;
        return GOLD;
    }

    // fase da lua por cálculo astronômico simples (lua nova conhecida: 2000-01-06 18:14 UTC)
    double moonAgeDays(long when) {
        double synodic = 29.53058867;
        double days = (when - 947182440000L) / 86400000.0;
        double age = days % synodic;
        return age < 0 ? age + synodic : age;
    }
    String moonName(double age) {
        if (age < 1.8) return "Lua nova";
        if (age < 5.5) return "Lua crescente";
        if (age < 9.2) return "Quarto crescente";
        if (age < 12.9) return "Gibosa crescente";
        if (age < 16.6) return "Lua cheia";
        if (age < 20.3) return "Gibosa minguante";
        if (age < 24.0) return "Quarto minguante";
        if (age < 27.7) return "Lua minguante";
        return "Lua nova";
    }
    String moonLabel() {
        double age = moonAgeDays(System.currentTimeMillis());
        int illum = (int) Math.round(50 * (1 - Math.cos(2 * Math.PI * age / 29.53058867)));
        return "☾ " + moonName(age) + " · " + illum + "% iluminada";
    }

    void showMoonCalendar() {
        StringBuilder s = new StringBuilder();
        s.append(moonLabel()).append("\n\nPróximas viradas de fase:\n");
        SimpleDateFormat f = new SimpleDateFormat("dd/MM (EEE)", new Locale("pt", "BR"));
        double[] marks = {0, 7.38, 14.77, 22.15};
        String[] names = {"Lua nova — plantar intenções", "Quarto crescente — agir",
                "Lua cheia — colher e celebrar", "Quarto minguante — limpar e soltar"};
        long now = System.currentTimeMillis();
        List<long[]> events = new ArrayList<>();
        for (int d = 0; d < 62; d++) {
            long t = now + d * 86400000L;
            double a0 = moonAgeDays(t), a1 = moonAgeDays(t + 86400000L);
            for (int i = 0; i < 4; i++)
                if ((a0 < marks[i] && a1 >= marks[i]) || (marks[i] == 0 && a1 < a0))
                    events.add(new long[]{t + 86400000L, i});
        }
        Collections.sort(events, (a, b) -> Long.compare(a[0], b[0]));
        for (int i = 0; i < Math.min(6, events.size()); i++)
            s.append("• ").append(f.format(new Date(events.get(i)[0])))
             .append(" — ").append(names[(int) events.get(i)[1]]).append("\n");
        s.append("\nFundo do acervo muda com a fase (Ajustes).");
        new AlertDialog.Builder(this).setTitle("☾ Calendário lunar")
                .setMessage(s.toString()).setPositiveButton("Fechar", null).show();
    }

    // trava com digital/senha do próprio aparelho (sem senha nova para decorar)
    void askCredential(boolean onlyPrivate) {
        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (km == null || !km.isDeviceSecure()) {
            sessionUnlocked = true;
            Toast.makeText(this, "Este aparelho não tem digital nem senha de tela, então a trava não tem o que pedir. Configure a tela de bloqueio do Android para usar.",
                    Toast.LENGTH_LONG).show();
            render();
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            try {
                BiometricPrompt prompt = new BiometricPrompt.Builder(this)
                        .setTitle("Acervo Esotérico")
                        .setSubtitle(onlyPrivate ? "Liberar livros privados" : "Desbloquear o acervo")
                        .setNegativeButton("Usar senha do aparelho", getMainExecutor(), (d, w) -> {
                            Intent i = km.createConfirmDeviceCredentialIntent("Acervo Esotérico", "Confirme para entrar");
                            if (i != null) startActivityForResult(i, onlyPrivate ? REQ_CREDENTIAL_PRIVATE : REQ_CREDENTIAL);
                        }).build();
                prompt.authenticate(new CancellationSignal(), getMainExecutor(),
                        new BiometricPrompt.AuthenticationCallback() {
                            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                                sessionUnlocked = true;
                                render(); refreshStatus(); remindStoppedBook();
                            }
                            @Override public void onAuthenticationError(int code, CharSequence msg) {
                                if (!onlyPrivate) {
                                    Intent i = km.createConfirmDeviceCredentialIntent("Acervo Esotérico", "Confirme para entrar");
                                    if (i != null) startActivityForResult(i, REQ_CREDENTIAL);
                                }
                            }
                        });
                return;
            } catch (Exception ignored) {}
        }
        Intent i = km.createConfirmDeviceCredentialIntent("Acervo Esotérico", "Confirme para entrar");
        if (i != null) startActivityForResult(i, onlyPrivate ? REQ_CREDENTIAL_PRIVATE : REQ_CREDENTIAL);
        else sessionUnlocked = true;
    }

    void remindStoppedBook() {
        try {
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            if (today.equals(prefs.getString("remindedDay", ""))) return;
            long week = 7L * 86400000L;
            for (Book b : books) {
                if (b.status == 1 && b.lastRead > 0
                        && System.currentTimeMillis() - b.lastRead > week && !b.priv) {
                    long days = (System.currentTimeMillis() - b.lastRead) / 86400000L;
                    prefs.edit().putString("remindedDay", today).apply();
                    new AlertDialog.Builder(this).setTitle("☾ Um livro espera por você")
                            .setMessage("\"" + b.title + "\" está parado há " + days + " dias"
                                    + (b.pageCount > 0 ? ", na página " + (b.page + 1) + " de " + b.pageCount : "")
                                    + ". Retomar de onde parou?")
                            .setPositiveButton("Continuar lendo", (x, y) -> openBook(b))
                            .setNegativeButton("Depois", null).show();
                    return;
                }
            }
        } catch (Exception ignored) {}
    }

    void addReadingMinutes(long mins) {
        if (mins <= 0) return;
        String key = "min_" + new SimpleDateFormat("yyyy-MM", Locale.US).format(new Date());
        prefs.edit().putLong(key, prefs.getLong(key, 0) + mins).apply();
    }
    long monthMinutes() {
        String key = "min_" + new SimpleDateFormat("yyyy-MM", Locale.US).format(new Date());
        return prefs.getLong(key, 0);
    }

    void shareMonthlyReport() {
        int read = 0, reading = 0, pages = 0;
        for (Book b : books) {
            if (b.status == 2) read++;
            if (b.status == 1) reading++;
            pages += Math.max(0, b.page);
        }
        List<Book> top = new ArrayList<>(books);
        Collections.sort(top, (a, b) -> Integer.compare(b.opens, a.opens));
        String mes = new SimpleDateFormat("MMMM 'de' yyyy", new Locale("pt", "BR")).format(new Date());
        StringBuilder s = new StringBuilder();
        s.append("☾ Acervo Esotérico — relatório de ").append(mes).append("\n\n");
        s.append("Tempo de leitura no mês: ").append(monthMinutes()).append(" min\n");
        s.append("Livros no acervo: ").append(books.size())
         .append(" · Lidos: ").append(read).append(" · Lendo: ").append(reading).append("\n");
        s.append("Páginas avançadas: ").append(pages)
         .append(" · Sequência: ").append(streak()).append(" dia(s)\n");
        s.append("Meta do ano: ").append(read).append(" de ").append(prefs.getInt("goal", 12)).append("\n");
        s.append(moonLabel()).append("\n");
        if (!top.isEmpty() && top.get(0).opens > 0) {
            s.append("\nMais relidos:\n");
            for (int i = 0; i < Math.min(5, top.size()) && top.get(i).opens > 0; i++)
                s.append(i + 1).append(". ").append(top.get(i).title)
                 .append(" (").append(top.get(i).opens).append(" aberturas)\n");
        }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "Acervo Esotérico — relatório mensal");
        i.putExtra(Intent.EXTRA_TEXT, s.toString());
        startActivity(Intent.createChooser(i, "Compartilhar relatório"));
    }

    // ---------- estudo ----------
    void showStudyMenu() {
        String[] items = {"📓 Diário de práticas", "🌙 Registro de sonhos", "🕯 Fichas de ritual",
                "Correspondências por tradição", "Trilha de estudo guiada",
                "Quiz do acervo", "Cartões de memória (glossário)"};
        new AlertDialog.Builder(this).setTitle("Estudo").setItems(items, (d, w) -> {
            if (w == 0) showEntries("journal", "📓 Diário de práticas", false);
            else if (w == 1) showEntries("dreams", "🌙 Registro de sonhos", false);
            else if (w == 2) showEntries("rituals", "🕯 Fichas de ritual", true);
            else if (w == 3) showCorrespondences();
            else if (w == 4) showTrail();
            else if (w == 5) startQuiz(0, 0);
            else showFlashcard(0);
        }).show();
    }

    JSONArray loadEntries(String key) {
        try { return new JSONArray(prefs.getString(key, "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }
    void saveEntries(String key, JSONArray arr) {
        prefs.edit().putString(key, arr.toString()).apply();
    }

    void showEntries(String key, String title, boolean ritual) {
        JSONArray arr = loadEntries(key);
        ScrollView sv = new ScrollView(this);
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding(40, 24, 40, 24);
        lay.setBackgroundColor(BG);
        sv.addView(lay);
        if (arr.length() == 0)
            lay.addView(tv("Nada registrado ainda. Toque em Novo registro.", 15, MUTED));
        for (int i = arr.length() - 1; i >= 0; i--) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            lay.addView(tv(o.optString("date", "") + " — " + o.optString("title", ""), 16, GOLD));
            String body = o.optString("body", "");
            if (!body.isEmpty()) lay.addView(tv(body, 14, TEXT));
            final int idx = i;
            Button del = ghost("Apagar este registro");
            del.setOnClickListener(v -> {
                JSONArray a2 = loadEntries(key);
                JSONArray out = new JSONArray();
                for (int j = 0; j < a2.length(); j++) if (j != idx) out.put(a2.opt(j));
                saveEntries(key, out);
                Toast.makeText(this, "Registro apagado.", Toast.LENGTH_SHORT).show();
            });
            lay.addView(del);
        }
        AlertDialog d = new AlertDialog.Builder(this).setTitle(title).setView(sv)
                .setPositiveButton("Novo registro", (x, y) -> addEntry(key, title, ritual))
                .setNegativeButton("Fechar", null).create();
        d.show();
    }

    void addEntry(String key, String title, boolean ritual) {
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding(40, 24, 40, 8);
        EditText t = new EditText(this);
        t.setHint(ritual ? "Nome do ritual" : "Título");
        lay.addView(t);
        EditText body = new EditText(this);
        body.setHint(ritual ? "Materiais, passos e resultado" : "Escreva aqui…");
        body.setMinLines(4);
        lay.addView(body);
        if (key.equals("journal") && !books.isEmpty()) {
            Book last = null;
            for (Book b : books) if (last == null || b.lastRead > last.lastRead) last = b;
            if (last != null && last.lastRead > 0)
                body.setHint("Prática de hoje… (livro em leitura: " + last.title + ")");
        }
        new AlertDialog.Builder(this).setTitle(title + " — novo").setView(lay)
                .setPositiveButton("Salvar", (x, y) -> {
                    try {
                        JSONArray arr = loadEntries(key);
                        JSONObject o = new JSONObject();
                        o.put("date", new SimpleDateFormat("dd/MM/yyyy", Locale.US).format(new Date()));
                        o.put("title", t.getText().toString().trim().isEmpty()
                                ? "Sem título" : t.getText().toString().trim());
                        o.put("body", body.getText().toString().trim());
                        arr.put(o);
                        saveEntries(key, arr);
                        Toast.makeText(this, "Registrado.", Toast.LENGTH_SHORT).show();
                        showEntries(key, title, ritual);
                    } catch (Exception ignored) {}
                }).setNegativeButton("Cancelar", null).show();
    }

    void showCorrespondences() {
        String[][] rows = {
            {"Goétia", "Planeta: Saturno/Marte · Elemento: Fogo · Cor: vermelho e preto · Erva: arruda · Dia: terça/sábado"},
            {"Tarot e Baralho", "Planeta: Mercúrio · Elemento: Ar · Cor: roxo e dourado · Erva: lavanda · Dia: quarta"},
            {"Bruxaria e Wicca", "Planeta: Lua/Vênus · Elemento: Terra e Água · Cor: verde e prata · Erva: alecrim · Dia: segunda/sexta"},
            {"Xamanismo", "Planeta: Terra · Elemento: os quatro · Cor: turquesa e ocre · Erva: sálvia · Dia: todos, ao amanhecer"},
            {"São Cipriano", "Planeta: Saturno · Elemento: Terra · Cor: preto e dourado · Erva: guiné · Dia: sábado"},
            {"Livro das Sombras", "Planeta: Lua · Elemento: Água · Cor: prata e azul-noite · Erva: artemísia · Dia: segunda"},
            {"Esoterismo", "Planeta: Júpiter · Elemento: Éter · Cor: dourado · Erva: louro · Dia: quinta"},
        };
        String[] names = new String[rows.length];
        for (int i = 0; i < rows.length; i++) names[i] = rows[i][0];
        new AlertDialog.Builder(this).setTitle("Correspondências").setItems(names, (d, w) ->
            new AlertDialog.Builder(this).setTitle(rows[w][0])
                    .setMessage(rows[w][1] + "\n\nCorrespondências tradicionais de referência — confira sempre no livro que você está estudando.")
                    .setPositiveButton("Fechar", null).show()).show();
    }

    void showTrail() {
        String[][] trails = {
            {"Goétia", "Ler a introdução e a história", "Conhecer os selos e hierarquias", "Montar o círculo e proteções", "Primeiro ritual simples registrado", "Diário de resultados por 30 dias"},
            {"Tarot e Baralho", "Conhecer os arcanos maiores", "Arcanos menores por naipe", "Tiragem de 3 cartas diária", "Leitura para outra pessoa", "Diário de tiragens por 30 dias"},
            {"Bruxaria e Wicca", "Roda do ano e sabás", "Montar o altar", "Primeiro feitiço simples", "Livro das Sombras iniciado", "Um sabá celebrado e registrado"},
            {"Xamanismo", "Respiração e centramento", "Animal de poder", "Jornada guiada registrada", "Trabalho com os elementos", "Diário de jornadas por 30 dias"},
        };
        String[] names = new String[trails.length];
        for (int i = 0; i < trails.length; i++) names[i] = trails[i][0];
        new AlertDialog.Builder(this).setTitle("Trilha de estudo").setItems(names, (d, w) -> {
            String[] steps = trails[w];
            Set<String> done = new HashSet<>(prefs.getStringSet("trail_" + w, new HashSet<>()));
            String[] labels = new String[steps.length - 1];
            boolean[] checked = new boolean[steps.length - 1];
            for (int i = 1; i < steps.length; i++) {
                labels[i - 1] = steps[i];
                checked[i - 1] = done.contains(String.valueOf(i));
            }
            new AlertDialog.Builder(this).setTitle("Trilha: " + steps[0])
                    .setMultiChoiceItems(labels, checked, (dd, which, isChecked) -> {
                        if (isChecked) done.add(String.valueOf(which + 1));
                        else done.remove(String.valueOf(which + 1));
                    })
                    .setPositiveButton("Salvar progresso", (x, y) ->
                        prefs.edit().putStringSet("trail_" + w, done).apply())
                    .setNegativeButton("Fechar", null).show();
        }).show();
    }

    static final String[][] GLOSSARY = {
        {"Goétia", "Arte de invocar espíritos, descrita na Chave Menor de Salomão."},
        {"Sigilo", "Símbolo que concentra uma intenção ou representa um espírito."},
        {"Arcano", "Carta do tarô; os maiores contam a jornada do Louco."},
        {"Sabá", "Festa da Roda do Ano na Wicca, ligada às estações."},
        {"Livro das Sombras", "Diário pessoal de feitiços, rituais e resultados."},
        {"Egrégora", "Forma-pensamento coletiva criada por um grupo."},
        {"Banimento", "Ritual de limpeza e proteção do espaço."},
        {"Correspondência", "Ligação simbólica entre planeta, cor, erva, dia e intenção."},
        {"Animal de poder", "Espírito aliado em forma animal, no xamanismo."},
        {"Lenormand", "Baralho cigano de 36 cartas, leitura direta e prática."},
    };

    void showFlashcard(int idx) {
        if (idx >= GLOSSARY.length) {
            Toast.makeText(this, "Cartões terminados. Volte amanhã para fixar.", Toast.LENGTH_LONG).show();
            return;
        }
        Set<String> known = new HashSet<>(prefs.getStringSet("flashKnown", new HashSet<>()));
        new AlertDialog.Builder(this)
                .setTitle("Cartão " + (idx + 1) + " de " + GLOSSARY.length
                        + (known.contains(GLOSSARY[idx][0]) ? " · já sei ✓" : ""))
                .setMessage(GLOSSARY[idx][0] + "\n\nToque em Virar para ver o significado.")
                .setPositiveButton("Virar", (x, y) ->
                    new AlertDialog.Builder(this).setTitle(GLOSSARY[idx][0])
                            .setMessage(GLOSSARY[idx][1])
                            .setPositiveButton("Já sei ✓", (a, b2) -> {
                                known.add(GLOSSARY[idx][0]);
                                prefs.edit().putStringSet("flashKnown", known).apply();
                                showFlashcard(idx + 1);
                            })
                            .setNegativeButton("Ainda não", (a, b2) -> showFlashcard(idx + 1))
                            .show())
                .setNegativeButton("Parar", null).show();
    }

    void startQuiz(int q, int score) {
        // perguntas do glossário + do próprio acervo
        List<String[]> qs = new ArrayList<>();
        for (String[] g : GLOSSARY) qs.add(g);
        Collections.shuffle(qs, new Random(new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date()).hashCode()));
        int totalQ = Math.min(5, qs.size());
        if (q >= totalQ) {
            new AlertDialog.Builder(this).setTitle("Quiz do acervo")
                    .setMessage("Você acertou " + score + " de " + totalQ + "."
                            + (score == totalQ ? "\nPerfeito. O grimório aprova. ☾" : "\nReleia os cartões de memória e tente de novo amanhã."))
                    .setPositiveButton("Fechar", null).show();
            return;
        }
        String[] item = qs.get(q);
        List<String> opts = new ArrayList<>();
        opts.add(item[1]);
        Random r = new Random(item[0].hashCode() + q);
        while (opts.size() < 3) {
            String cand = GLOSSARY[r.nextInt(GLOSSARY.length)][1];
            if (!opts.contains(cand)) opts.add(cand);
        }
        Collections.shuffle(opts, r);
        new AlertDialog.Builder(this)
                .setTitle("Quiz " + (q + 1) + "/" + totalQ + " — o que é " + item[0] + "?")
                .setItems(opts.toArray(new String[0]), (d, w) -> {
                    boolean ok = opts.get(w).equals(item[1]);
                    Toast.makeText(this, ok ? "Certo! ✓" : "Não foi dessa vez.", Toast.LENGTH_SHORT).show();
                    startQuiz(q + 1, score + (ok ? 1 : 0));
                }).show();
    }

    // ---------- desejos e apresentação ----------
    void showWishlist() {
        JSONArray arr = loadEntries("wishlist");
        ScrollView sv = new ScrollView(this);
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setPadding(40, 24, 40, 24);
        lay.setBackgroundColor(BG);
        sv.addView(lay);
        if (arr.length() == 0)
            lay.addView(tv("Nenhum livro desejado ainda.", 15, MUTED));
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            lay.addView(tv("☾ " + o.optString("title", ""), 16, GOLD));
            if (!o.optString("body", "").isEmpty())
                lay.addView(tv(o.optString("body", ""), 14, MUTED));
            final int idx = i;
            Button del = ghost("Tirar da lista");
            del.setOnClickListener(v -> {
                JSONArray a2 = loadEntries("wishlist");
                JSONArray out = new JSONArray();
                for (int j = 0; j < a2.length(); j++) if (j != idx) out.put(a2.opt(j));
                saveEntries("wishlist", out);
                Toast.makeText(this, "Tirado da lista de desejos.", Toast.LENGTH_SHORT).show();
            });
            lay.addView(del);
        }
        new AlertDialog.Builder(this).setTitle("Lista de desejos").setView(sv)
                .setPositiveButton("Adicionar livro", (x, y) -> addEntry("wishlist", "Lista de desejos", false))
                .setNegativeButton("Fechar", null).show();
    }

    void presentationMode(int idx) {
        List<Book> vis = visibleBooks();
        if (vis.isEmpty()) {
            Toast.makeText(this, "Nenhum livro para apresentar nesse filtro.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (idx >= vis.size()) idx = 0;
        Book b = vis.get(idx);
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        lay.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        lay.setPadding(40, 30, 40, 30);
        lay.setBackgroundColor(BG);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        File cover = coverFile(b);
        if (cover.exists()) iv.setImageBitmap(BitmapFactory.decodeFile(cover.getPath()));
        else iv.setBackgroundColor(CARD);
        lay.addView(iv, new LinearLayout.LayoutParams(520, 730));
        TextView t = tv(b.title, 22, accentFor(b.cat));
        t.setGravity(android.view.Gravity.CENTER);
        lay.addView(t);
        TextView meta = tv(b.cat + (b.pageCount > 0 ? " · " + b.pageCount + " páginas" : "")
                + " · " + STATUS[b.status], 15, MUTED);
        meta.setGravity(android.view.Gravity.CENTER);
        lay.addView(meta);
        final int next = idx + 1;
        AlertDialog d = new AlertDialog.Builder(this).setView(lay)
                .setPositiveButton(next < vis.size() ? "Próximo ▶" : "Recomeçar", (x, y) -> presentationMode(next))
                .setNegativeButton("Fechar", null).create();
        lay.setOnClickListener(v -> { d.dismiss(); presentationMode(next); });
        d.show();
    }

    // ---------- som ambiente gerado no aparelho (chuva/biblioteca) ----------
    void toggleAmbient() {
        if (ambientOn) stopAmbient();
        else startAmbient();
    }
    void startAmbient() {
        try {
            int rate = 22050;
            int minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            ambientTrack = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(rate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(Math.max(minBuf, rate))
                    .setTransferMode(AudioTrack.MODE_STREAM).build();
            ambientOn = true;
            ambientTrack.play();
            new Thread(() -> {
                Random r = new Random();
                short[] buf = new short[2048];
                double last = 0;
                while (ambientOn && ambientTrack != null) {
                    for (int i = 0; i < buf.length; i++) {
                        double white = r.nextDouble() * 2 - 1;
                        last = last * 0.96 + white * 0.04; // ruído marrom suave, tipo chuva
                        buf[i] = (short) (last * 9000);
                    }
                    try { ambientTrack.write(buf, 0, buf.length); }
                    catch (Exception e) { break; }
                }
            }).start();
            Toast.makeText(this, "Som ambiente ligado: chuva suave gerada no aparelho.", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            ambientOn = false;
            Toast.makeText(this, "Som ambiente não abriu neste aparelho.", Toast.LENGTH_LONG).show();
        }
    }
    void stopAmbient() {
        ambientOn = false;
        try {
            if (ambientTrack != null) { ambientTrack.stop(); ambientTrack.release(); }
        } catch (Exception ignored) {}
        ambientTrack = null;
    }

    @Override protected void onDestroy() {
        stopAmbient();
        super.onDestroy();
        if (tts != null) { tts.stop(); tts.shutdown(); }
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
