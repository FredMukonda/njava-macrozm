package njava.macrozm;

import org.knowm.xchart.XYChart;

import java.time.LocalDate;

/**
 * The Scilab macrozm names, for people who know the toolbox: {@code import static njava.macrozm.Mzm.*;} then
 * mzm_categories(), mzm_releases("Balance of Payment"), mzm_fortnightly("Inflation"), mzm_show(t, "USD") ...
 * Each calls the matching {@link MacroZM} or {@link MzmTable} method.
 */
public final class Mzm {
    private Mzm() { }

    public static void mzm_categories() { MacroZM.categories(); }
    public static MzmFiles mzm_releases(String category) { return MacroZM.releases(category); }
    public static MzmFiles mzm_releases(String category, int maxn) { return MacroZM.releases(category, maxn); }
    public static MzmFiles mzm_search(String words) { return MacroZM.search(words); }
    public static String mzm_download(String url) { return MacroZM.download(url); }
    public static String mzm_download(String url, boolean force) { return MacroZM.download(url, force); }
    public static String mzm_download(MzmFiles rel, int k) { return rel.download(k); }
    public static String mzm_get(String category, String pattern) { return MacroZM.get(category, pattern); }
    public static MzmTable mzm_get(String category, String pattern, String sheet) { return MacroZM.get(category, pattern, sheet); }
    public static MzmTable mzm_get(String category, String pattern, int sheet) { return MacroZM.get(category, pattern, sheet); }
    public static String[] mzm_fortnightly() { return MacroZM.fortnightly(); }
    public static MzmTable mzm_fortnightly(String sheet) { return MacroZM.fortnightly(sheet); }
    public static MzmTable mzm_fortnightly(int sheet) { return MacroZM.fortnightly(sheet); }
    public static void mzm_highlights() { MacroZM.highlights(); }
    public static void mzm_highlights(int n) { MacroZM.highlights(n); }
    public static MzmTable mzm_avgrates() { return MacroZM.avgrates(); }
    public static MzmTable mzm_avgrates(String rate) { return MacroZM.avgrates(rate); }
    public static MzmTable mzm_avgrates(String rate, boolean keep) { return MacroZM.avgrates(rate, keep); }
    public static void mzm_zamstats() { MacroZM.zamstats(); }
    public static MzmTable mzm_zamstats(String what) { return MacroZM.zamstats(what); }
    public static MzmTable mzm_zamstats(String what, String sheet) { return MacroZM.zamstats(what, sheet); }
    public static MzmTable mzm_zamstats(String what, int sheet) { return MacroZM.zamstats(what, sheet); }
    public static MzmFiles mzm_zsfiles() { return MacroZM.zsfiles(); }
    public static MzmFiles mzm_zsfiles(String pattern) { return MacroZM.zsfiles(pattern); }
    public static String[] mzm_xlsx_sheets(String file) { return MacroZM.sheets(file); }
    public static Xlsx.Sheet mzm_read_xlsx(String file, String sheet) { return MacroZM.readXlsx(file, sheet); }
    public static Xlsx.Sheet mzm_read_xlsx(String file, int sheet) { return MacroZM.readXlsx(file, sheet); }
    public static MzmTable mzm_table(String file, String sheet) { return MacroZM.table(file, sheet); }
    public static MzmTable mzm_table(String file, int sheet) { return MacroZM.table(file, sheet); }
    public static void mzm_show(MzmTable t) { t.show(); }
    public static void mzm_show(MzmTable t, String... which) { t.show(which); }
    public static void mzm_show(MzmTable t, int... which) { t.show(which); }
    public static void mzm_plot(MzmTable t) { t.plot(); }
    public static void mzm_plot(MzmTable t, String... which) { t.plot(which); }
    public static void mzm_plot(MzmTable t, int... which) { t.plot(which); }
    public static XYChart mzm_chart(MzmTable t, String title, String... which) { return t.chart(title, which); }
    public static MzmTable mzm_range(MzmTable t, String from, String to) { return t.range(from, to); }
    public static MzmTable.Series mzm_series(MzmTable t, String which) { return t.series(which); }
    public static MzmTable.Series mzm_series(MzmTable t, int which) { return t.series(which); }
    public static void mzm_tocsv(MzmTable t, String file) { t.toCsv(file); }
    public static LocalDate mzm_xldate(double serial) { return MacroZM.xldate(serial); }
    public static String mzm_datestr(LocalDate d) { return MacroZM.datestr(d); }
    public static void mzm_config() { MacroZM.config(); }
}
