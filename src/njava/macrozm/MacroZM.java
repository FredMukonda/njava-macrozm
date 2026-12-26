package njava.macrozm;

import tech.tablesaw.api.IntColumn;
import tech.tablesaw.api.StringColumn;
import tech.tablesaw.api.Table;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Zambian macroeconomic data in NJava: Bank of Zambia statistics (www.boz.zm) and Zambia Statistics Agency
 * spreadsheets (www.zamstats.gov.zm), read straight from the websites into clean time-series tables.
 * Java version of the Scilab toolbox macrozm.
 *
 * <pre>
 *   MacroZM.categories();                                   // what BoZ publishes
 *   MzmFiles rel = MacroZM.releases("Balance of Payment");  // files of one category, newest first
 *   MacroZM.highlights();                                   // latest fortnightly highlights
 *   MzmTable fx  = MacroZM.fortnightly("K-USD Exchange Rates");
 *   MzmTable cpi = MacroZM.fortnightly("Inflation");
 *   MzmTable bop = MacroZM.get("Balance of Payment", "", "BPM6 Analytical Quarterly");
 *   MzmTable avg = MacroZM.avgrates();                      // daily average exchange rates (kept in a local archive)
 *   MzmTable q   = MacroZM.zamstats("qgdp", "constant");    // ZamStats quarterly real GDP
 *   fx.show("mid-rate");  fx.plot("mid-rate");  fx.series("mid").last();
 * </pre>
 * Downloaded files are kept in ~/.njava/macrozm (see {@link #cacheDir(String)}).
 */
public final class MacroZM {
    private MacroZM() { }

    // ------------------------------------------------------------------ settings

    static String baseUrl = "https://www.boz.zm";
    static Path cacheDir = Path.of(System.getProperty("user.home"), ".njava", "macrozm");
    static boolean verbose = true, trace = false;
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";
    private static HttpClient http;
    private static Function<String, byte[]> downloader;     // tests: url -> bytes

    /** Prints the settings. */
    public static void config() {
        System.out.println();
        System.out.println("  MacroZM settings");
        System.out.println("  baseurl   " + baseUrl);
        System.out.println("  cachedir  " + cacheDir);
        System.out.println("  verbose   " + verbose + "   (print tables and lists after each call)");
        System.out.println("  trace     " + trace + "   (also print download addresses and cache paths)");
    }

    /** true (default): the reading functions print what they found. */
    public static void verbose(boolean v) { verbose = v; }
    /** true: also print download addresses and cache paths. */
    public static void trace(boolean t) { trace = t; }
    /** Folder for downloaded files (default ~/.njava/macrozm). */
    public static void cacheDir(String dir) { cacheDir = Path.of(dir); }
    /** The folder for downloaded files. */
    public static String cacheDir() { return cacheDir.toString(); }
    /** Bank of Zambia web address (default https://www.boz.zm). */
    public static void baseUrl(String url) { baseUrl = url.replaceAll("/+$", ""); }
    /** For tests: answer downloads from a function (url -> bytes) instead of the internet; null to switch back. */
    public static void downloader(Function<String, byte[]> f) { downloader = f; zsDown = null; }

    // ------------------------------------------------------------------ Bank of Zambia: categories and releases

    record Cat(String name, String id, int tid) { }

    private static List<Cat> cats;

    /** Prints the statistics categories published by the Bank of Zambia (the list is kept for the session). */
    public static void categories() {
        List<Cat> c = cats(false);
        System.out.println();
        System.out.println("  Bank of Zambia statistics categories");
        for (Cat x : c) System.out.println(String.format("  %4d  %s", x.tid, MzmTable.ascii(x.name)));
        System.out.println();
        System.out.println("  Use MacroZM.releases(\"<name or number>\") to list the files of one.");
    }

    /** The categories as a table: name, id (API uuid), tid (number). refresh = true reloads them. */
    public static Table categoryTable(boolean refresh) {
        List<Cat> c = cats(refresh);
        return Table.create("BoZ statistics categories").addColumns(
                IntColumn.create("tid", c.stream().mapToInt(Cat::tid).toArray()),
                StringColumn.create("name", c.stream().map(Cat::name).toArray(String[]::new)),
                StringColumn.create("id", c.stream().map(Cat::id).toArray(String[]::new)));
    }

    private static synchronized List<Cat> cats(boolean refresh) {
        if (cats != null && !refresh) return cats;
        Object r = api("taxonomy_term/statistics");
        List<Cat> out = new ArrayList<>();
        for (Object d : list(at(r, "data")))
            out.add(new Cat(str(at(d, "attributes", "name")).strip(), str(at(d, "id")), (int) num(at(d, "attributes", "drupal_internal__tid"))));
        out.sort(Comparator.comparingInt(Cat::tid));
        cats = out;
        return out;
    }

    /** A category by name, part of a name, number (tid) or uuid. */
    static Cat findCat(String c) {
        List<Cat> all = cats(false);
        String s = c.strip();
        if (s.matches("\\d+")) for (Cat x : all) if (x.tid == Integer.parseInt(s)) return x;
        if (s.length() == 36 && s.contains("-")) for (Cat x : all) if (x.id.equals(s)) return x;
        String lc = s.toLowerCase(Locale.ROOT);
        for (Cat x : all) if (x.name.toLowerCase(Locale.ROOT).equals(lc)) return x;
        Cat best = null;
        for (Cat x : all)
            if (x.name.toLowerCase(Locale.ROOT).contains(lc) && (best == null || x.name.length() < best.name.length())) best = x;
        if (best != null) return best;
        StringBuilder b = new StringBuilder();
        for (Cat x : all) b.append("\n  ").append(x.name);
        throw new IllegalArgumentException("MacroZM: no category matches \"" + c + "\". Categories are:" + b);
    }

    /** The files published in one BoZ category, newest first ("balance of payment", part of a name or the category number). */
    public static MzmFiles releases(String category) { return releases(category, Integer.MAX_VALUE); }

    /** The files of the newest maxn releases of a category. */
    public static MzmFiles releases(String category, int maxn) {
        MzmFiles f = releasesQuiet(findCat(category), maxn);
        if (verbose) f.print();
        return f;
    }

    /** The files of a category by its number (see categories()). */
    public static MzmFiles releases(int category) { return releases(String.valueOf(category)); }

    private static MzmFiles releasesQuiet(Cat cat, int maxn) {
        int lim = 50, off = 0, nrel = 0;
        List<MzmFiles.File> out = new ArrayList<>();
        while (true) {
            String q = "node/statistics?filter%5Bfield_series.id%5D=" + cat.id
                    + "&include=field_statistic_files&sort=-field_publication_date,-drupal_internal__nid"
                    + "&page%5Blimit%5D=" + lim + "&page%5Boffset%5D=" + off;
            Object r = api(q);
            List<Object> data = list(at(r, "data"));
            Map<String, Object> files = new HashMap<>();
            for (Object it : list(at(r, "included")))
                if ("file--file".equals(at(it, "type"))) files.put(str(at(it, "id")), at(it, "attributes"));
            for (Object d : data) {
                if (nrel >= maxn) break;
                nrel++;
                Object a = at(d, "attributes");
                String pd = at(a, "field_publication_date") instanceof String s ? s : left(str(at(a, "created")), 10);
                String ch = left(str(at(a, "changed")), 10);
                for (Object fj : list(at(d, "relationships", "field_statistic_files", "data"))) {
                    Object fa = files.get(str(at(fj, "id")));
                    if (fa == null) continue;
                    String lb = at(fj, "meta", "description") instanceof String s ? s : "";
                    out.add(new MzmFiles.File(str(at(a, "title")).strip(), pd, ch, str(at(fa, "filename")),
                            baseUrl + str(at(fa, "uri", "url")), MzmFiles.mimeShort(str(at(fa, "filemime"))),
                            num(at(fa, "filesize")), (long) num(at(fa, "drupal_internal__fid")), lb, cat.name));
                }
            }
            if (data.size() < lim || nrel >= maxn) break;
            off += lim;
        }
        return new MzmFiles(cat.name, out);
    }

    /** Searches every category for files whose title or file name contain all the words ("interest rates", "IIP"). */
    public static MzmFiles search(String words) { return search(words, 100); }

    /** Search, scanning at most maxn releases per category. */
    public static MzmFiles search(String words, int maxn) {
        List<MzmFiles.File> out = new ArrayList<>();
        String[] w = words.toLowerCase(Locale.ROOT).strip().split("\\s+");
        for (Cat c : cats(false)) {
            for (MzmFiles.File f : releasesQuiet(c, maxn).files()) {
                String hay = (f.title() + " | " + f.filename() + " | " + f.label()).toLowerCase(Locale.ROOT);
                boolean ok = true;
                for (String x : w) if (!hay.contains(x)) { ok = false; break; }
                if (ok) out.add(f);
            }
        }
        MzmFiles r = new MzmFiles("Files matching \"" + words + "\"", out);
        if (verbose) r.print(Math.max(15, out.size()));
        return r;
    }

    /** Text contains the pattern (case ignored), or all of its words in any order. */
    static boolean matches(String text, String pattern) {
        if (pattern == null || pattern.isBlank()) return true;
        String h = text.toLowerCase(Locale.ROOT), p = pattern.toLowerCase(Locale.ROOT).strip();
        if (h.contains(p)) return true;
        for (String x : p.split("\\s+")) if (!h.contains(x)) return false;
        return true;
    }

    // ------------------------------------------------------------------ Bank of Zambia: files and tables

    /** Downloads the newest file of a category (whose title or file name matches the pattern; "" = any) and returns its local path. */
    public static String get(String category, String pattern) { return newest(category, pattern)[0]; }

    /** The newest matching file of a category, read as a table from one sheet (name, part of a name or alias). */
    public static MzmTable get(String category, String pattern, String sheet) {
        String[] f = newest(category, pattern);
        return table(f[0], sheet, f[1]);
    }

    /** The newest matching file of a category, read as a table from a sheet chosen by number (from 1). */
    public static MzmTable get(String category, String pattern, int sheet) {
        String[] f = newest(category, pattern);
        return tableAt(f[0], sheet, f[1]);
    }

    /** Sheet names of the newest matching file of a category (printed). */
    public static String[] sheets(String category, String pattern) { return sheets(newest(category, pattern)[0]); }

    private static String[] newest(String category, String pattern) {
        Cat cat = findCat(category);
        MzmFiles rel = releasesQuiet(cat, Integer.MAX_VALUE);
        if (rel.size() == 0) throw new IllegalArgumentException("MacroZM.get: the category \"" + cat.name + "\" has no files");
        MzmFiles.File best = null;
        for (MzmFiles.File f : rel.files())
            if (matches(f.title() + " | " + f.filename() + " | " + f.label(), pattern) && (best == null || f.fid() > best.fid())) best = f;
        if (best == null)
            throw new IllegalArgumentException("MacroZM.get: no file of \"" + cat.name + "\" matches \"" + pattern
                    + "\". Run MacroZM.releases(\"" + cat.name + "\") to see them.");
        String path = download(best.url(), false);       // newest = uploaded last (BoZ sometimes puts a new file on an old page)
        if (trace) System.out.println("  " + best.filename() + " (page updated " + best.updated() + ")\n  -> " + path);
        return new String[]{path, best.filename() + " (BoZ, " + best.date() + ")"};
    }

    /** The BoZ "Fortnightly time series" workbook: downloads the newest one and prints its sheets. */
    public static String[] fortnightly() { return sheets("Monetary and Financial Statistics", "fortnightly timeseries"); }

    /** One sheet of the fortnightly time-series workbook ("K-USD Exchange Rates", "Inflation", "T-bill", "money supply" ...). */
    public static MzmTable fortnightly(String sheet) { return get("Monetary and Financial Statistics", "fortnightly timeseries", sheet); }

    /** One sheet of the fortnightly time-series workbook by number (from 1). */
    public static MzmTable fortnightly(int sheet) { return get("Monetary and Financial Statistics", "fortnightly timeseries", sheet); }

    /** Text highlights of the newest Fortnightly Statistics release (exchange rate, T-bill yields, CPI, copper ...). */
    public static void highlights() { highlights(1); }

    /** Text highlights of the n newest Fortnightly Statistics releases. */
    public static void highlights(int n) {
        Table h = highlightTable(n);
        String last = "";
        for (int i = 0; i < h.rowCount(); i++) {
            String d = h.stringColumn("date").get(i);
            if (!d.equals(last)) { System.out.println(); System.out.println("  Fortnightly Statistics, " + d); last = d; }
            System.out.println("  - " + MzmTable.ascii(h.stringColumn("text").get(i)));
        }
    }

    /** Highlights as a table (date, text), one bullet per row. */
    public static Table highlightTable(int n) {
        Cat cat = findCat("Fortnightly Statistics");
        Object r = api("node/statistics?filter%5Bfield_series.id%5D=" + cat.id + "&sort=-field_publication_date&page%5Blimit%5D=" + Math.min(n, 50));
        List<String> date = new ArrayList<>(), txt = new ArrayList<>();
        List<Object> data = list(at(r, "data"));
        for (int i = 0; i < Math.min(n, data.size()); i++) {
            Object a = at(data.get(i), "attributes");
            if (!(at(a, "field_statistic_description", "value") instanceof String html)) continue;
            for (String b : bullets(html)) { date.add(str(at(a, "field_publication_date"))); txt.add(b); }
        }
        return Table.create("BoZ fortnightly highlights").addColumns(StringColumn.create("date", date), StringColumn.create("text", txt));
    }

    /** Plain-text items of an HTML list. */
    static List<String> bullets(String html) {
        String s = html.replaceAll("(?i)</li>|</p>|<br\\s*/?>", "\n").replace("&nbsp;", " ");
        s = s.replaceAll("<[^>]*>", "");
        s = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
                .replace("&#8217;", "'").replace("&rsquo;", "'").replace("&ndash;", "-").replace("&amp;", "&");
        List<String> out = new ArrayList<>();
        for (String line : s.split("\n")) {
            String t = TableReader.squeeze(Xlsx.clean(line).replace('\u00A0', ' '));
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    // ------------------------------------------------------------------ average exchange rates

    /** BoZ daily average exchange rates, mid rates (Kwacha per USD, GBP, EUR, ZAR ...), merged with the local archive. */
    public static MzmTable avgrates() { return avgrates("mid", true); }

    /** Average exchange rates: rate = "mid", "buying", "selling" or "all"; merged with the local archive. */
    public static MzmTable avgrates(String rate) { return avgrates(rate, true); }

    /**
     * Average exchange rates from https://www.boz.zm/markets-securities/average-exchange-rates. The website shows only
     * the last few days, so every call also saves the rates in boz_average_exchange_rates.csv in the cache folder
     * (keep = true); run it regularly and the archive becomes a long series. keep = false: only what the website shows.
     */
    public static MzmTable avgrates(String rate, boolean keep) {
        String rt = rate == null ? "mid" : rate.strip().toLowerCase(Locale.ROOT);
        if (rt.equals("buy")) rt = "buying";
        if (rt.equals("sell")) rt = "selling";
        if (!List.of("mid", "buying", "selling", "all").contains(rt))
            throw new IllegalArgumentException("MacroZM.avgrates: rate must be \"mid\", \"buying\", \"selling\" or \"all\"");
        List<String> dates = new ArrayList<>(), cur = new ArrayList<>();
        List<Double> buy = new ArrayList<>(), sell = new ArrayList<>();
        for (int off = 0; ; off += 50) {
            Object r = api("node/exchange_rates?include=field_average_exchange_rates&sort=-field_average_exchange_rate_date"
                    + "&page%5Blimit%5D=50&page%5Boffset%5D=" + off);
            Map<String, Object[]> par = new HashMap<>();
            for (Object it : list(at(r, "included"))) {
                Object a = at(it, "attributes");
                if (at(a, "currency") != null && at(a, "buying") != null && at(a, "selling") != null)
                    par.put(str(at(it, "id")), new Object[]{str(at(a, "currency")).strip().toUpperCase(Locale.ROOT),
                            toDouble(at(a, "buying")), toDouble(at(a, "selling"))});
            }
            List<Object> data = list(at(r, "data"));
            for (Object d : data) {
                Object a = at(d, "attributes");
                String ds = at(a, "field_average_exchange_rate_date") instanceof String s && !s.isEmpty() ? left(s, 10) : left(str(at(a, "created")), 10);
                for (Object ref : list(at(d, "relationships", "field_average_exchange_rates", "data"))) {
                    Object[] p = par.get(str(at(ref, "id")));
                    if (p == null) continue;
                    dates.add(ds); cur.add((String) p[0]); buy.add((Double) p[1]); sell.add((Double) p[2]);
                }
            }
            if (data.size() < 50) break;
        }
        if (dates.isEmpty()) throw new IllegalStateException("MacroZM.avgrates: the website returned no exchange rates");
        // wide table: one row per date, buying / selling / mid per currency (USD GBP EUR ZAR first)
        List<String> order = new ArrayList<>(List.of("USD", "GBP", "EUR", "ZAR"));
        TreeSet<String> all = new TreeSet<>(cur);
        List<String> cu = new ArrayList<>();
        for (String c : order) if (all.contains(c)) cu.add(c);
        for (String c : all) if (!order.contains(c)) cu.add(c);
        List<String> labels = new ArrayList<>();
        for (String c : cu) { labels.add(c + " buying"); labels.add(c + " selling"); labels.add(c + " mid"); }
        TreeMap<String, double[]> rows = new TreeMap<>();
        for (int i = 0; i < dates.size(); i++) {
            double[] row = rows.computeIfAbsent(dates.get(i), x -> nanRow(labels.size()));
            int c = cu.indexOf(cur.get(i));
            row[3 * c] = buy.get(i);
            row[3 * c + 1] = sell.get(i);
            row[3 * c + 2] = (buy.get(i) + sell.get(i)) / 2;
        }
        if (keep) rows = rateArchive(rows, labels);
        List<Integer> sel = new ArrayList<>();
        for (int j = 0; j < labels.size(); j++) if (rt.equals("all") || labels.get(j).endsWith(" " + rt)) sel.add(j);
        String[] per = rows.keySet().toArray(new String[0]);
        LocalDate[] dd = new LocalDate[per.length];
        double[][] V = new double[per.length][sel.size()];
        int i = 0;
        for (var e : rows.entrySet()) {
            dd[i] = LocalDate.parse(e.getKey());
            for (int j = 0; j < sel.size(); j++) V[i][j] = sel.get(j) < e.getValue().length ? e.getValue()[sel.get(j)] : Double.NaN;
            i++;
        }
        String[] lab = sel.stream().map(labels::get).toArray(String[]::new);
        MzmTable t = new MzmTable("https://www.boz.zm/markets-securities/average-exchange-rates",
                "BoZ average exchange rates, " + rt + " (Kwacha per unit of currency)", "", "vertical", per, dd, lab, V);
        if (verbose) {
            System.out.print(t.render(firstN(Math.min(8, lab.length)), 10));
            if (keep && trace) System.out.println("  archive (" + per.length + " days): " + cacheDir.resolve(ARCHIVE));
        }
        return t;
    }

    private static final String ARCHIVE = "boz_average_exchange_rates.csv";

    private static double[] nanRow(int n) { double[] r = new double[n]; Arrays.fill(r, Double.NaN); return r; }

    private static int[] firstN(int n) { int[] k = new int[n]; for (int i = 0; i < n; i++) k[i] = i; return k; }

    /** Merges the rates with the CSV archive in the cache folder (the website wins for dates it shows) and saves it again. */
    private static TreeMap<String, double[]> rateArchive(TreeMap<String, double[]> rows, List<String> labels) {
        Path f = cacheDir.resolve(ARCHIVE);
        try {
            Files.createDirectories(cacheDir);
            if (Files.exists(f)) {
                List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
                if (lines.size() >= 2) {
                    String[] head = lines.get(0).split(",", -1);
                    int[] map = new int[head.length];
                    for (int j = 1; j < head.length; j++) {
                        String h = head[j].strip();
                        if (!labels.contains(h)) labels.add(h);
                        map[j] = labels.indexOf(h);
                    }
                    for (var e : rows.entrySet()) if (e.getValue().length < labels.size()) e.setValue(extend(e.getValue(), labels.size()));
                    for (int i = 1; i < lines.size(); i++) {
                        String[] v = lines.get(i).split(",", -1);
                        if (v.length < 1 || v[0].isBlank() || rows.containsKey(v[0].strip())) continue;
                        double[] row = nanRow(labels.size());
                        for (int j = 1; j < Math.min(v.length, head.length); j++)
                            if (!v[j].isBlank()) try { row[map[j]] = Double.parseDouble(v[j].strip()); } catch (NumberFormatException ignored) { }
                        rows.put(v[0].strip(), row);
                    }
                }
            }
            StringBuilder b = new StringBuilder("date");
            for (String l : labels) b.append(',').append(l);
            b.append('\n');
            for (var e : rows.entrySet()) {
                b.append(e.getKey());
                double[] row = extend(e.getValue(), labels.size());
                for (double x : row) b.append(',').append(Double.isNaN(x) ? "" : String.valueOf(x));
                b.append('\n');
            }
            Files.writeString(f, b.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.out.println("  (could not update the archive " + f + ": " + e.getMessage() + ")");
        }
        TreeMap<String, double[]> out = new TreeMap<>();
        for (var e : rows.entrySet()) out.put(e.getKey(), extend(e.getValue(), labels.size()));
        return out;
    }

    private static double[] extend(double[] r, int n) {
        if (r.length >= n) return r;
        double[] o = nanRow(n);
        System.arraycopy(r, 0, o, 0, r.length);
        return o;
    }

    // ------------------------------------------------------------------ ZamStats

    /** shortcut | file name pattern | description | default sheet */
    static final String[][] ZS_SHORTCUTS = {
            {"qgdp", "QGDP", "Quarterly GDP by industry, current and constant prices (sheets \"current\", \"constant\")", ""},
            {"gdp", "Annual_GDP", "Annual GDP: by industry (\"current\", \"constant\"), \"expenditure\", \"income\"", ""},
            {"provincial gdp", "Provincial_GDP", "Provincial GDP by industry, one sheet per year (no time axis: use readXlsx)", ""},
            {"trade", "SUMMARY-OF-TRADE", "Exports, imports, re-exports and trade balance, K million, 1964-2022", "1"},
            {"copper", "COPPER-PRODUCTION-1960-2023", "Copper production, tonnes, yearly 1994-2022 (other sheets: 2018-2023 monthly, 1960s)", "2000-2022"},
            {"copper monthly", "MONTHLY-PRODUCTION-OF-COPPER", "Monthly copper production (tonnes), Jan 2018 - May 2023", "1"},
            {"copper cobalt", "Copper-Cobalt", "Copper and cobalt exports by HS code (ZMW, USD, kg), 2015-2023", ""},
            {"crop forecast", "Crop-Forecast-Survey", "Crop Forecast Survey tables (newest season)", ""},
            {"supply use", "Supply-Use", "2010 Supply and Use / Input-Output tables", ""},
            {"agri trade", "Agricultural-Product", "Agricultural exports and imports by product, past 10 years", ""},
            {"transport", "Mode-of-Transport", "Trade by mode of transport, 2018-2022", ""}};

    /** Prints what ZamStats data the shortcuts reach. */
    public static void zamstats() {
        System.out.println();
        System.out.println("  Zambia Statistics Agency (www.zamstats.gov.zm) spreadsheets");
        System.out.println();
        for (String[] s : ZS_SHORTCUTS) System.out.println(String.format("  %-16s %s", "\"" + s[0] + "\"", s[2]));
        System.out.println();
        System.out.println("  Example:  MzmTable q = MacroZM.zamstats(\"qgdp\", \"constant\");  q.plot(\"GDP at market prices\");");
        System.out.println("  All files: MacroZM.zsfiles()    sheets of one: MacroZM.zamstatsSheets(\"gdp\")");
    }

    /**
     * A ZamStats spreadsheet as a table, for shortcuts with a usual sheet ("trade", "copper", "copper monthly") or
     * one-sheet files. For other files it prints the sheet names and returns null: then give the sheet.
     */
    public static MzmTable zamstats(String what) {
        String[] f = zsFile(what);
        String[] sh = Xlsx.sheets(f[0]);
        String s1 = sh.length == 1 ? "1" : "";
        String[] sc = shortcut(what);
        if (sc != null && !sc[3].isEmpty()) s1 = sc[3];
        if (s1.isEmpty()) {
            if (verbose) {
                System.out.println();
                System.out.println("  " + f[1] + ". Sheets:");
                for (String s : sh) System.out.println("    " + MzmTable.ascii(s.strip()));
                System.out.println("  Read one with MacroZM.zamstats(\"" + what + "\", \"<sheet>\")");
            }
            return null;
        }
        return s1.equals("1") ? tableAt(f[0], 1, f[1]) : table(f[0], s1, f[1]);
    }

    /** One sheet of a ZamStats spreadsheet (a shortcut such as "qgdp", "gdp", or part of a file name). */
    public static MzmTable zamstats(String what, String sheet) {
        String[] f = zsFile(what);
        return table(f[0], sheet, f[1]);
    }

    /** One sheet of a ZamStats spreadsheet by number (from 1). */
    public static MzmTable zamstats(String what, int sheet) {
        String[] f = zsFile(what);
        return tableAt(f[0], sheet, f[1]);
    }

    /** Sheet names of the newest ZamStats file for a shortcut or file name (printed). */
    public static String[] zamstatsSheets(String what) { return sheets(zsFile(what)[0]); }

    /** Local path of the newest ZamStats file for a shortcut or file name (downloaded once). */
    public static String zamstatsFile(String what) { return zsFile(what)[0]; }

    private static String[] shortcut(String what) {
        String w = norm(what);
        for (String[] s : ZS_SHORTCUTS) if (norm(s[0]).equals(w)) return s;
        return null;
    }

    private static SiteException zsDown;       // the last failure of the ZamStats website, remembered for two minutes
    private static long zsDownAt;

    private static String[] zsFile(String what) {
        String[] sc = shortcut(what);
        String pat = sc == null ? what : sc[1];
        List<MzmFiles.File> fl;
        if (zsDown != null && System.nanoTime() - zsDownAt < 120_000_000_000L && !zsMatch(savedList(), pat).isEmpty())
            return zsSaved(what, pat, zsDown);                       // it was down a moment ago: do not wait for it again
        try { fl = zsList(); zsDown = null; }
        catch (SiteException e) { zsDown = e; zsDownAt = System.nanoTime(); return zsSaved(what, pat, e); }
        MzmFiles.File hit = null;
        for (MzmFiles.File f : zsMatch(fl, pat)) { hit = f; break; }       // the list is newest first
        if (hit == null)
            throw new IllegalArgumentException("MacroZM.zamstats: no ZamStats spreadsheet matches \"" + what
                    + "\". Run MacroZM.zamstats() for shortcuts or MacroZM.zsfiles() for all files.");
        String path;
        try { path = download(hit.url(), false); }
        catch (SiteException e) { return zsSaved(what, pat, e); }
        if (trace) System.out.println("  " + hit.filename() + " (uploaded " + hit.date() + ")\n  -> " + path);
        return new String[]{path, hit.filename() + " (ZamStats, " + hit.date() + ")"};
    }

    /** The website does not answer: the newest copy saved on this computer, with a note, or an error that says why there is none. */
    private static String[] zsSaved(String what, String pat, SiteException why) {
        List<MzmFiles.File> k = zsMatch(savedList(), pat);
        if (k.isEmpty())
            throw new IllegalStateException(zsProblem(why) + " There is no saved copy of \"" + what + "\" on this computer. Try again later, or save the workbook in "
                    + cacheDir + " under a name that starts with zamstats_ and contains " + pat + ", or read it with MacroZM.table(\"<file>\", \"<sheet>\").", why);
        MzmFiles.File f = k.get(0);
        System.out.println("  NOTE: " + zsProblem(why));
        System.out.println("        Using the copy saved on this computer: " + f.filename() + " (" + f.date() + "). ZamStats may have newer data.");
        return new String[]{download(f.url(), false), f.filename() + " (ZamStats, saved copy, " + f.date() + ")"};
    }

    private static String zsProblem(SiteException e) {
        return e.answered ? "The ZamStats website (www.zamstats.gov.zm) is down or under maintenance (" + e.reason + "). Your internet connection is working."
                : "The ZamStats website (www.zamstats.gov.zm) could not be reached (" + e.reason + "). Check the internet connection; the website may also be down.";
    }

    /** ZamStats workbooks in the cache folder, newest first: by the upload month in the name, else by the date of the file. */
    private static List<MzmFiles.File> savedList() {
        List<MzmFiles.File> out = new ArrayList<>();
        java.io.File[] fs = cacheDir.toFile().listFiles((d, n) -> n.toLowerCase(Locale.ROOT).startsWith("zamstats_") && n.toLowerCase(Locale.ROOT).endsWith(".xlsx"));
        if (fs == null) return out;
        for (java.io.File f : fs) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)zamstats_(\\d{4})_(\\d{2})_.*").matcher(f.getName());
            String date = m.matches() ? m.group(1) + "-" + m.group(2)
                    : java.time.Instant.ofEpochMilli(f.lastModified()).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString();
            out.add(new MzmFiles.File(f.getName(), date, "", f.getName(), f.toPath().toUri().toString(), "xlsx", f.length(), f.lastModified(), "", "ZamStats, saved copy"));
        }
        out.sort(Comparator.comparing(MzmFiles.File::date).thenComparingLong(MzmFiles.File::fid).reversed());
        return out;
    }

    /** The spreadsheets published by ZamStats, newest upload first. */
    public static MzmFiles zsfiles() { return zsfiles(""); }

    /** ZamStats spreadsheets whose file name or title contain the text ("gdp", "copper" ...). */
    public static MzmFiles zsfiles(String pattern) {
        List<MzmFiles.File> fl;
        String what = "ZamStats spreadsheets";
        try { fl = zsList(); }
        catch (SiteException e) {
            fl = savedList();
            if (fl.isEmpty()) throw new IllegalStateException(zsProblem(e) + " There are no saved copies on this computer.", e);
            System.out.println("  NOTE: " + zsProblem(e) + " These are the copies saved on this computer.");
            what += " saved on this computer";
        }
        MzmFiles r = new MzmFiles(what + (pattern.isBlank() ? "" : " matching \"" + pattern + "\""),
                pattern.isBlank() ? fl : zsMatch(fl, pattern));
        if (verbose) r.print(Math.max(15, r.size()));
        return r;
    }

    private static List<MzmFiles.File> zsList() {
        String api = "https://www.zamstats.gov.zm/wp-json/wp/v2/media?per_page=100"
                + "&mime_type=application/vnd.openxmlformats-officedocument.spreadsheetml.sheet&_fields=id,date,source_url,title";
        List<MzmFiles.File> out = new ArrayList<>();
        for (int page = 1; page <= 10; page++) {
            Object r;
            try { r = api(api + "&page=" + page); }
            catch (SiteException e) { if (page == 1 || e.status != 400) throw e; break; }    // past the last page WordPress answers 400
            if (!(r instanceof List<?> items)) break;
            for (Object it : items) {
                String u = str(at(it, "source_url"));
                out.add(new MzmFiles.File(Xlsx.clean(htmlText(str(at(it, "title", "rendered")))), left(str(at(it, "date")), 10), "",
                        u.substring(u.lastIndexOf('/') + 1), u, "xlsx", Double.NaN, (long) num(at(it, "id")), "", "ZamStats"));
            }
            if (items.size() < 100) break;
        }
        out.sort(Comparator.comparingLong(MzmFiles.File::fid).reversed());
        return out;
    }

    private static List<MzmFiles.File> zsMatch(List<MzmFiles.File> fl, String pattern) {
        String p = norm(pattern);
        List<MzmFiles.File> k = new ArrayList<>();
        if (!p.isEmpty()) for (MzmFiles.File f : fl) if (norm(f.filename() + " " + f.title()).contains(p)) k.add(f);
        if (k.isEmpty()) {
            List<String> ws = new ArrayList<>();
            for (String t : pattern.toLowerCase(Locale.ROOT).split("[ \\-_/.]+")) { String q = norm(t); if (!q.isEmpty()) ws.add(q); }
            if (!ws.isEmpty())
                for (MzmFiles.File f : fl) {
                    String h = norm(f.filename() + " " + f.title());
                    boolean ok = true;
                    for (String q : ws) if (!h.contains(q)) { ok = false; break; }
                    if (ok) k.add(f);
                }
        }
        return k;
    }

    private static String htmlText(String s) {
        return s.replace("&#8211;", "-").replace("&#8217;", "'").replace("&amp;", "&").replace("&#038;", "&").replaceAll("<[^>]*>", "");
    }

    // ------------------------------------------------------------------ spreadsheets

    /** Sheet names of an .xlsx file (printed when verbose). */
    public static String[] sheets(String xlsxFile) {
        String[] s = Xlsx.sheets(xlsxFile);
        if (verbose) {
            System.out.println("  sheets:");
            for (int i = 0; i < s.length; i++) System.out.println(String.format("  %3d  %s", i + 1, MzmTable.ascii(s[i].strip())));
        }
        return s;
    }

    /** One sheet of an .xlsx file as a clean time-series table (the time axis is found automatically). */
    public static MzmTable table(String xlsxFile, String sheet) { return table(xlsxFile, sheet, xlsxFile); }

    /** One sheet (by number from 1) of an .xlsx file as a time-series table. */
    public static MzmTable table(String xlsxFile, int sheet) { return tableAt(xlsxFile, sheet, xlsxFile); }

    private static MzmTable table(String file, String sheet, String source) {
        MzmTable t = TableReader.build(Xlsx.read(file, sheet), source);
        if (verbose) t.summary();
        return t;
    }

    private static MzmTable tableAt(String file, int sheet, String source) {
        MzmTable t = TableReader.build(Xlsx.read(file, sheet), source);
        if (verbose) t.summary();
        return t;
    }

    /** The raw cells of one sheet (when a sheet has no time axis), e.g. readXlsx(file, "2023").print(). */
    public static Xlsx.Sheet readXlsx(String xlsxFile, String sheet) { return Xlsx.read(xlsxFile, sheet); }

    /** The raw cells of one sheet by number (from 1). */
    public static Xlsx.Sheet readXlsx(String xlsxFile, int sheet) { return Xlsx.read(xlsxFile, sheet); }

    // ------------------------------------------------------------------ downloads

    /** Downloads a file into the cache folder (once) and returns its local path. */
    public static String download(String url) { return download(url, false); }

    /** Downloads a file; force = true downloads it again even if it is in the cache. */
    public static String download(String url, boolean force) {
        if (url.startsWith("file:")) return Path.of(URI.create(url)).toString();      // a copy that is already on this computer
        String tail;
        int u = url.indexOf("/wp-content/uploads/"), k = url.lastIndexOf("/files/");
        if (u >= 0) tail = "zamstats_" + url.substring(u + 20);           // ZamStats re-uses file names: keep year/month
        else if (k >= 0) tail = url.substring(k + 7);
        else tail = url.substring(url.lastIndexOf('/') + 1);
        int q = tail.indexOf('?');
        if (q >= 0) tail = tail.substring(0, q);
        String name = safeName(urlDecode(tail.replace("/", "_")));
        Path path = cacheDir.resolve(name);
        if (Files.exists(path) && !force) return path.toString();
        if (trace) System.out.println("  downloading " + url);
        else if (verbose) System.out.println("  MacroZM: downloading " + name + " ...");
        byte[] body = fetch(url, Duration.ofSeconds(180));
        if (name.toLowerCase(Locale.ROOT).endsWith(".xlsx") && !(body.length > 1 && body[0] == 'P' && body[1] == 'K'))      // e.g. a maintenance page
            throw new SiteException("MacroZM: " + url + " did not give an Excel workbook; the website may be under maintenance.", 200, true, "it sent a web page instead of the workbook");
        try {
            Files.createDirectories(cacheDir);
            Path tmp = Files.createTempFile(cacheDir, "dl", ".part");
            Files.write(tmp, body);
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("MacroZM: could not save " + path + ": " + e.getMessage());
        }
        return path.toString();
    }

    static String urlDecode(String s) {
        try { return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8); } catch (RuntimeException e) { return s; }
    }

    /** Letters, digits, - _ . and blanks are kept; anything else becomes _. */
    static String safeName(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) b.append(Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == '.' || c == ' ' ? c : '_');
        return b.toString();
    }

    // ------------------------------------------------------------------ web access

    /** A website that gives no data. answered: it was reached, so the internet connection works. */
    private static final class SiteException extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        final int status; final boolean answered; final String reason;
        SiteException(String message, int status, boolean answered, String reason) { super(message); this.status = status; this.answered = answered; this.reason = reason; }
    }

    /** GET https://www.boz.zm/jsonapi/<query> (or a full address) and decode the JSON answer. */
    static Object api(String query) {
        String url = query.startsWith("http") ? query : baseUrl + "/jsonapi/" + query;
        byte[] b = fetch(url, Duration.ofSeconds(60));
        String s = new String(b, StandardCharsets.UTF_8);
        if (s.startsWith("\uFEFF")) s = s.substring(1);
        try { return Json.parse(s); }
        catch (RuntimeException e) { throw new SiteException("MacroZM: the answer of " + url + " is not JSON: " + e.getMessage(), 200, true, "it sent a web page instead of data"); }
    }

    private static byte[] fetch(String url, Duration timeout) {
        if (downloader != null) {
            byte[] b = downloader.apply(url);
            if (b == null) throw new IllegalStateException("MacroZM: the test downloader gave nothing for " + url);
            return b;
        }
        Exception last = null;
        int status = 0;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                if (http == null) http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                        .connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build();
                HttpRequest rq = HttpRequest.newBuilder(URI.create(url.replace(" ", "%20"))).timeout(timeout)
                        .header("User-Agent", UA).header("Accept", "application/vnd.api+json,application/json,*/*").build();
                HttpResponse<InputStream> rs = http.send(rq, HttpResponse.BodyHandlers.ofInputStream());
                status = rs.statusCode();
                byte[] body;
                try (InputStream in = rs.body()) { body = in.readAllBytes(); }
                if (status == 200) return body;
                if (status == 400 || status == 404) break;                    // no use trying again
                last = new IOException("HTTP " + status);
            } catch (IOException e) {
                last = e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            sleep(1500L * attempt);                                     // the BoZ server sometimes answers 503 under load
        }
        if (status != 400 && status != 404) {
            byte[] c = curl(url, timeout);                               // as the Scilab toolbox can: curl.exe ships with Windows 10/11
            if (c != null) return c;
        }
        String why = status != 0 ? "HTTP " + status : last == null ? "interrupted" : last.getMessage() != null ? last.getMessage() : last.getClass().getSimpleName();
        throw new SiteException("MacroZM: could not get " + url + " (" + why + "). " + (status != 0
                ? "The website answered, so your internet connection is working: the page is missing or the website is down. Try again later."
                : "Check the internet connection and try again."), status, status != 0, why);
    }

    private static byte[] curl(String url, Duration timeout) {
        String exe = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "curl.exe" : "curl";
        try {
            Path tmp = Files.createTempFile("njava-mzm", ".bin");
            Process p = new ProcessBuilder(exe, "-s", "-f", "-L", "--compressed", "--connect-timeout", "20", "--max-time",
                    String.valueOf(timeout.toSeconds()), "-A", UA, "-o", tmp.toString(), url.replace(" ", "%20"))
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            boolean done = p.waitFor(timeout.toSeconds() + 15, java.util.concurrent.TimeUnit.SECONDS);
            if (!done) { p.destroyForcibly(); Files.deleteIfExists(tmp); return null; }
            byte[] b = p.exitValue() == 0 ? Files.readAllBytes(tmp) : null;
            Files.deleteIfExists(tmp);
            return b == null || b.length == 0 ? null : b;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    // JSON helpers: at(x, "a", "b") walks maps; list(x) is the list or empty
    static Object at(Object x, String... keys) {
        Object o = x;
        for (String k : keys) {
            if (!(o instanceof Map<?, ?> m)) return null;
            o = m.get(k);
        }
        return o;
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Object x) {
        if (x instanceof List<?> l) return (List<Object>) l;
        if (x instanceof Map<?, ?>) return List.of(x);
        return List.of();
    }

    static String str(Object o) { return o == null ? "" : o instanceof Double d && d == Math.rint(d) ? String.valueOf(d.longValue()) : o.toString(); }
    static double num(Object o) { return o instanceof Number n ? n.doubleValue() : toDouble(o); }
    static Double toDouble(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(str(o).strip()); } catch (NumberFormatException e) { return Double.NaN; }
    }
    private static String left(String s, int n) { return s.length() <= n ? s : s.substring(0, n); }

    // ------------------------------------------------------------------ small tools (also used by the tests)

    /** Excel serial number -> date (46353 -> 2026-11-27). */
    public static LocalDate xldate(double serial) {
        return LocalDate.of(1899, 12, 30).plusDays((long) Math.floor(serial));
    }

    /** yyyy-mm-dd ("" for null). */
    public static String datestr(LocalDate d) { return d == null ? "" : d.toString(); }

    /** A period label as the last day of the period ("2026 Q2" -> 2026-06-30, "Jan,/2026" -> 2026-01-31); null when unreadable. */
    public static LocalDate parsePeriod(String s) { return TableReader.parsePeriod(s); }

    /** Excel column letters -> number ("A" -> 1, "XFD" -> 16384). */
    public static int colIndex(String letters) { return Xlsx.colIndex(letters); }

    /** Column number -> Excel letters (27 -> "AA"). */
    public static String colName(int j) {
        StringBuilder s = new StringBuilder();
        while (j > 0) { int r = (j - 1) % 26; s.insert(0, (char) ('A' + r)); j = (j - 1) / 26; }
        return s.toString();
    }

    /** Lower case, letters and digits only ("T-Bill " -> "tbill"): how sheet and file names are compared. */
    public static String norm(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toLowerCase(Locale.ROOT).toCharArray()) if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z')) b.append(c);
        return b.toString();
    }

    /** The longest run of years going up or down by one ([2022 2021 2020 2019] -> all true). */
    public static boolean[] yearRun(double... v) { return TableReader.yearRun(v); }

    /** true when a text looks like a period: 2026 Q1, Q1 2026, Jan-2026, January 2026, 2026-01, 2026M01, 31/01/2026 ... */
    public static boolean isPeriod(String s) { return TableReader.isPeriodText(s); }

    /** Decimal year of a date (2026-06-30 is about 2026.5). */
    public static double decYear(LocalDate d) {
        int y = d.getYear();
        double len = d.lengthOfYear();
        return y + (d.getDayOfYear() - 0.5) / len;
    }

    static long days(LocalDate a, LocalDate b) { return ChronoUnit.DAYS.between(a, b); }
}
