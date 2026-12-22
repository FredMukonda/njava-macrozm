package njava.macrozm;

import njava.Plot;
import org.knowm.xchart.XYChart;
import org.knowm.xchart.XYSeries;
import org.knowm.xchart.style.Styler;
import org.knowm.xchart.style.markers.SeriesMarkers;
import tech.tablesaw.api.DateColumn;
import tech.tablesaw.api.DoubleColumn;
import tech.tablesaw.api.StringColumn;
import tech.tablesaw.api.Table;

import java.awt.BasicStroke;
import java.awt.Color;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * A clean time-series table from a Bank of Zambia or ZamStats spreadsheet: time runs down the rows, one column per
 * series. Made by {@link MacroZM#table}, {@link MacroZM#get}, {@link MacroZM#fortnightly}, {@link MacroZM#avgrates}
 * and {@link MacroZM#zamstats}.
 *
 * <pre>
 *   fx.show();                       // last 20 periods, first series
 *   fx.show("mid-rate");             // series whose name contains "mid-rate"
 *   fx.range("2025-01", "").show(1, 3);
 *   fx.plot("mid-rate");
 *   double last = fx.series("mid").last();
 * </pre>
 */
public final class MzmTable {
    /** Where the table came from (file or web page). */
    public final String source;
    /** Sheet name (or a description). */
    public final String sheet;
    /** Text above the headers that is not part of the series names (e.g. "K'Million"). */
    public final String title;
    /** "vertical" (dates down a column), "horizontal" (periods across a row) or "month grid". */
    public final String orientation;
    /** Period labels as shown in the sheet, or yyyy-mm-dd. */
    public final String[] periods;
    /** End of each period (null when a label cannot be read as a date). */
    public final LocalDate[] dates;
    /** Series names built from the header cells. */
    public final String[] labels;
    /** values[period][series], NaN for missing values. */
    public final double[][] values;

    MzmTable(String source, String sheet, String title, String orientation, String[] periods, LocalDate[] dates,
             String[] labels, double[][] values) {
        this.source = source; this.sheet = sheet; this.title = title == null ? "" : title; this.orientation = orientation;
        this.periods = periods; this.dates = dates; this.labels = labels; this.values = values;
    }

    /** Number of periods (rows). */
    public int periods() { return periods.length; }
    /** Number of series (columns). */
    public int series() { return labels.length; }

    // ------------------------------------------------------------------ picking series

    private static final String[][] CURRENCY = {{"pound", "GBP"}, {"pounds", "GBP"}, {"sterling", "GBP"}, {"british pound", "GBP"},
            {"uk pound", "GBP"}, {"euro", "EUR"}, {"euros", "EUR"}, {"rand", "ZAR"}, {"south african rand", "ZAR"},
            {"dollar", "USD"}, {"dollars", "USD"}, {"us dollar", "USD"}, {"us$", "USD"}, {"$", "USD"},
            {"yuan", "CNY"}, {"renminbi", "CNY"}, {"kwacha", "ZMW"}};

    /** Column indices (0-based) for names: an exact name picks that series, otherwise every name containing the text (case ignored); "pound", "euro", "rand" ... work. */
    int[] pick(String... which) {
        List<Integer> k = new ArrayList<>();
        List<String> ws = new ArrayList<>();
        for (String w : which) if (w != null && !w.isBlank()) ws.add(w);
        if (ws.isEmpty()) { int[] all = new int[labels.length]; for (int i = 0; i < all.length; i++) all[i] = i; return all; }
        for (String w0 : ws) {
            String w = w0.strip().toLowerCase(Locale.ROOT);
            for (String[] a : CURRENCY) if (a[0].equals(w)) { w = a[1].toLowerCase(Locale.ROOT); break; }
            int before = k.size();
            for (int j = 0; j < labels.length; j++) if (labels[j].strip().equalsIgnoreCase(w)) { k.add(j); break; }   // the exact name wins
            if (k.size() == before)
                for (int j = 0; j < labels.length; j++) if (labels[j].toLowerCase(Locale.ROOT).contains(w)) k.add(j);
            if (k.size() == before) throw new IllegalArgumentException("no series name contains \"" + w0 + "\". Available series:" + list());
        }
        return k.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Column indices (0-based) for series numbers counted from 1. */
    int[] pick(int... which) {
        int[] k = new int[which.length];
        for (int i = 0; i < which.length; i++) {
            if (which[i] < 1 || which[i] > labels.length)
                throw new IllegalArgumentException("series number " + which[i] + " out of range 1.." + labels.length + ". Available series:" + list());
            k[i] = which[i] - 1;
        }
        return k;
    }

    private String list() {
        StringBuilder b = new StringBuilder();
        for (int j = 0; j < labels.length; j++) b.append(String.format("%n  %3d  %s", j + 1, labels[j]));
        return b.toString();
    }

    private int[] first(int n) { int[] k = new int[Math.min(n, labels.length)]; for (int i = 0; i < k.length; i++) k[i] = i; return k; }

    /** One series without its missing values: by number (from 1). */
    public Series series(int which) { return seriesAt(pick(which)[0]); }

    /** One series without its missing values: the first whose name contains the text ("mid", "pound", "current account" ...). */
    public Series series(String which) { return seriesAt(pick(which)[0]); }

    private Series seriesAt(int k) {
        List<Integer> ok = new ArrayList<>();
        for (int i = 0; i < values.length; i++) if (!Double.isNaN(values[i][k])) ok.add(i);
        double[] v = new double[ok.size()];
        LocalDate[] d = new LocalDate[ok.size()];
        String[] p = new String[ok.size()];
        for (int i = 0; i < v.length; i++) { v[i] = values[ok.get(i)][k]; d[i] = dates[ok.get(i)]; p[i] = periods[ok.get(i)]; }
        return new Series(labels[k], p, d, v);
    }

    /** A whole column (with NaN for missing values), by name. */
    public double[] column(String which) { int k = pick(which)[0]; double[] v = new double[values.length]; for (int i = 0; i < v.length; i++) v[i] = values[i][k]; return v; }

    /** A whole column (with NaN for missing values), by number from 1. */
    public double[] column(int which) { int k = pick(which)[0]; double[] v = new double[values.length]; for (int i = 0; i < v.length; i++) v[i] = values[i][k]; return v; }

    /** One series of a table: its values with dates and period labels (missing values dropped). */
    public static final class Series {
        public final String name;
        public final String[] periods;
        public final LocalDate[] dates;
        public final double[] values;

        Series(String name, String[] periods, LocalDate[] dates, double[] values) {
            this.name = name; this.periods = periods; this.dates = dates; this.values = values;
        }

        public int size() { return values.length; }
        /** The latest value (NaN when empty). */
        public double last() { return values.length == 0 ? Double.NaN : values[values.length - 1]; }
        /** The date of the latest value. */
        public LocalDate lastDate() { return dates.length == 0 ? null : dates[dates.length - 1]; }
        /** The period label of the latest value, as in the sheet. */
        public String lastPeriod() { return periods.length == 0 ? "" : periods[periods.length - 1]; }
        /** Percent change over k periods: 100 (x_t / x_{t-k} - 1); the first k values are NaN. */
        public double[] pctChange(int k) {
            double[] g = new double[values.length];
            for (int i = 0; i < g.length; i++) g[i] = i < k ? Double.NaN : 100 * (values[i] / values[i - k] - 1);
            return g;
        }
        /** Decimal years of the dates (e.g. 2026-06-30 = 2026.5), for regressions and charts. */
        public double[] time() {
            double[] t = new double[dates.length];
            for (int i = 0; i < t.length; i++) t[i] = dates[i] == null ? Double.NaN : MacroZM.decYear(dates[i]);
            return t;
        }

        @Override public String toString() {
            return values.length == 0 ? name + ": no values"
                    : name + ": " + values.length + " values, " + periods[0] + " to " + lastPeriod() + ", last " + fmt(last());
        }
    }

    // ------------------------------------------------------------------ periods

    /** The periods between two dates, inclusive: "yyyy-mm-dd", "yyyy-mm" or "yyyy" ("" = open end); yyyy-mm and yyyy mean the whole month or year. */
    public MzmTable range(String from, String to) {
        LocalDate d0 = bound(from, false), d1 = bound(to, true);
        if (d0 != null && d1 != null && d0.isAfter(d1)) throw new IllegalArgumentException("range: the start date is after the end date");
        List<Integer> k = new ArrayList<>();
        for (int i = 0; i < dates.length; i++) {
            LocalDate d = dates[i];
            if (d == null) continue;
            if ((d0 == null || !d.isBefore(d0)) && (d1 == null || !d.isAfter(d1))) k.add(i);
        }
        if (k.isEmpty() && periods.length > 0)
            System.out.println("  range: no period between " + (d0 == null ? "the start" : d0) + " and " + (d1 == null ? "the end" : d1)
                    + " (the table runs from " + periods[0] + " to " + periods[periods.length - 1] + ")");
        return rows(k);
    }

    /** The periods from a date to the end ("yyyy-mm-dd", "yyyy-mm" or "yyyy"). */
    public MzmTable from(String from) { return range(from, ""); }

    /** The last n periods. */
    public MzmTable last(int n) {
        List<Integer> k = new ArrayList<>();
        for (int i = Math.max(0, values.length - n); i < values.length; i++) k.add(i);
        return rows(k);
    }

    /** Only some series (by name; part of a name is enough). */
    public MzmTable select(String... which) { return cols(pick(which)); }

    /** Only some series (by number from 1). */
    public MzmTable select(int... which) { return cols(pick(which)); }

    private MzmTable rows(List<Integer> k) {
        String[] p = new String[k.size()];
        LocalDate[] d = new LocalDate[k.size()];
        double[][] v = new double[k.size()][];
        for (int i = 0; i < p.length; i++) { p[i] = periods[k.get(i)]; d[i] = dates[k.get(i)]; v[i] = values[k.get(i)].clone(); }
        return new MzmTable(source, sheet, title, orientation, p, d, labels.clone(), v);
    }

    private MzmTable cols(int[] k) {
        String[] l = new String[k.length];
        double[][] v = new double[values.length][k.length];
        for (int j = 0; j < k.length; j++) { l[j] = labels[k[j]]; for (int i = 0; i < values.length; i++) v[i][j] = values[i][k[j]]; }
        return new MzmTable(source, sheet, title, orientation, periods.clone(), dates.clone(), l, v);
    }

    // ------------------------------------------------------------------ frequency, changes and merging

    /** Monthly averages (daily or weekly data to months; the date is the end of the month). */
    public MzmTable monthly() { return aggregate("month", "mean"); }
    /** Quarterly averages. */
    public MzmTable quarterly() { return aggregate("quarter", "mean"); }
    /** Yearly averages. */
    public MzmTable yearly() { return aggregate("year", "mean"); }

    /**
     * Changes the frequency: freq = "month", "quarter" or "year"; how = "mean", "last" (end of period) or "sum".
     * Periods without a readable date are dropped.
     */
    public MzmTable aggregate(String freq, String how) {
        String f = freq.strip().toLowerCase(Locale.ROOT), h = how.strip().toLowerCase(Locale.ROOT);
        if (!List.of("month", "quarter", "year").contains(f)) throw new IllegalArgumentException("aggregate: freq must be \"month\", \"quarter\" or \"year\"");
        if (!List.of("mean", "last", "sum").contains(h)) throw new IllegalArgumentException("aggregate: how must be \"mean\", \"last\" or \"sum\"");
        java.util.TreeMap<LocalDate, List<Integer>> groups = new java.util.TreeMap<>();
        for (int i = 0; i < dates.length; i++) {
            LocalDate d = dates[i];
            if (d == null) continue;
            LocalDate end = f.equals("month") ? java.time.YearMonth.from(d).atEndOfMonth()
                    : f.equals("quarter") ? java.time.YearMonth.of(d.getYear(), 3 * ((d.getMonthValue() - 1) / 3) + 3).atEndOfMonth()
                    : LocalDate.of(d.getYear(), 12, 31);
            groups.computeIfAbsent(end, x -> new ArrayList<>()).add(i);
        }
        int n = groups.size(), m = labels.length;
        String[] p = new String[n];
        LocalDate[] d = new LocalDate[n];
        double[][] v = new double[n][m];
        int r = 0;
        for (var e : groups.entrySet()) {
            LocalDate end = e.getKey();
            d[r] = end;
            p[r] = f.equals("month") ? MON3[end.getMonthValue() - 1] + " " + end.getYear()
                    : f.equals("quarter") ? end.getYear() + " Q" + (end.getMonthValue() / 3) : String.valueOf(end.getYear());
            for (int j = 0; j < m; j++) {
                double sum = 0, last = Double.NaN;
                int k = 0;
                for (int i : e.getValue()) { double x = values[i][j]; if (!Double.isNaN(x)) { sum += x; k++; last = x; } }
                v[r][j] = k == 0 ? Double.NaN : h.equals("mean") ? sum / k : h.equals("sum") ? sum : last;
            }
            r++;
        }
        return new MzmTable(source, sheet + " (" + f + "ly " + h + ")", title, orientation, p, d, labels.clone(), v);
    }

    /** Percent change over k periods for every series: 100 (x_t / x_{t-k} - 1), e.g. pctChange(12) on monthly data is the annual rate. */
    public MzmTable pctChange(int k) {
        double[][] v = new double[values.length][labels.length];
        for (int i = 0; i < values.length; i++)
            for (int j = 0; j < labels.length; j++)
                v[i][j] = i < k ? Double.NaN : 100 * (values[i][j] / values[i - k][j] - 1);
        String[] l = new String[labels.length];
        for (int j = 0; j < l.length; j++) l[j] = labels[j] + " (% change, " + k + ")";
        return new MzmTable(source, sheet + " (% change over " + k + " periods)", title, orientation, periods.clone(), dates.clone(), l, v);
    }

    /** Renames the series (as many names as series), e.g. before merging tables. */
    public MzmTable rename(String... names) {
        if (names.length != labels.length) throw new IllegalArgumentException("rename: give " + labels.length + " names");
        return new MzmTable(source, sheet, title, orientation, periods.clone(), dates.clone(), names.clone(), values);
    }

    /**
     * Puts tables side by side on their common dates (end of period), e.g. monthly exchange rates and monthly CPI:
     * MzmTable.merge(fx.monthly(), cpi). Only dates found in every table are kept; use the same frequency for all.
     */
    public static MzmTable merge(MzmTable... ts) {
        if (ts.length == 0) throw new IllegalArgumentException("merge: give at least one table");
        // monthly or lower frequency: match by calendar month (BoZ dates months by their first day, others by their last)
        boolean byMonth = true;
        for (MzmTable t : ts) {
            java.util.Set<java.time.YearMonth> seen = new HashSet<>();
            for (LocalDate d : t.dates) if (d != null && !seen.add(java.time.YearMonth.from(d))) byMonth = false;
        }
        final boolean bm = byMonth;
        java.util.function.Function<LocalDate, LocalDate> key = d -> bm ? java.time.YearMonth.from(d).atEndOfMonth() : d;
        java.util.TreeSet<LocalDate> common = null;
        for (MzmTable t : ts) {
            java.util.TreeSet<LocalDate> s = new java.util.TreeSet<>();
            for (LocalDate d : t.dates) if (d != null) s.add(key.apply(d));
            if (common == null) common = s; else common.retainAll(s);
        }
        List<String> lab = new ArrayList<>();
        for (MzmTable t : ts) lab.addAll(Arrays.asList(t.labels));
        int n = common.size();
        String[] p = new String[n];
        LocalDate[] d = common.toArray(new LocalDate[0]);
        double[][] v = new double[n][lab.size()];
        for (int r = 0; r < n; r++) {
            int c = 0;
            for (int q = 0; q < ts.length; q++) {
                MzmTable t = ts[q];
                int i = -1;
                for (int z = 0; z < t.dates.length && i < 0; z++) if (t.dates[z] != null && key.apply(t.dates[z]).equals(d[r])) i = z;
                if (q == 0) p[r] = t.periods[i].equals(MacroZM.datestr(t.dates[i])) ? MacroZM.datestr(d[r]) : t.periods[i];
                for (int j = 0; j < t.labels.length; j++) v[r][c++] = t.values[i][j];
            }
        }
        StringBuilder sh = new StringBuilder();
        for (MzmTable t : ts) sh.append(sh.length() == 0 ? "" : " + ").append(t.sheet);
        return new MzmTable("merged", sh.toString(), "", "vertical", p, d, lab.toArray(new String[0]), v);
    }

    static LocalDate bound(String x, boolean isEnd) {
        if (x == null || x.isBlank()) return null;
        String s = x.strip();
        String[] v = s.split("-");
        try {
            int[] n = Arrays.stream(v).mapToInt(Integer::parseInt).toArray();
            switch (n.length) {
                case 1: return isEnd ? LocalDate.of(n[0], 12, 31) : LocalDate.of(n[0], 1, 1);
                case 2: return isEnd ? java.time.YearMonth.of(n[0], n[1]).atEndOfMonth() : LocalDate.of(n[0], n[1], 1);
                case 3: return LocalDate.of(n[0], n[1], n[2]);
                default: break;
            }
        } catch (RuntimeException ignored) { }
        throw new IllegalArgumentException("cannot read the date \"" + s + "\" (use yyyy-mm-dd, yyyy-mm or yyyy)");
    }

    // ------------------------------------------------------------------ printing

    /** Prints the last 20 periods of the first 8 series. */
    public void show() { print(first(8), 20); }
    /** Prints the last 20 periods of the named series (part of a name is enough; "USD", "pound", "mid-rate" ...). */
    public void show(String... which) { print(which.length == 0 ? first(8) : pick(which), 20); }
    /** Prints the last 20 periods of series chosen by number (from 1). */
    public void show(int... which) { print(which.length == 0 ? first(8) : pick(which), 20); }
    /** Prints every period of the named series (all of the first 8 when none are named). */
    public void showAll(String... which) { print(which.length == 0 ? first(8) : pick(which), Integer.MAX_VALUE); }

    /** The latest rows as a table and the numbered list of all series (what the reading functions print). */
    public void summary() {
        print(first(6), 10);
        System.out.println();
        System.out.println(String.format("  %d periods (%s to %s), %d series:", periods.length,
                periods.length == 0 ? "-" : periods[0], periods.length == 0 ? "-" : periods[periods.length - 1], labels.length));
        for (int j = 0; j < labels.length; j++) System.out.println(String.format("  %3d  %s", j + 1, labels[j]));
        System.out.println("  Show others with t.show(\"name\") or t.show(1, 3); plot with t.plot(\"name\")");
    }

    private void print(int[] which, int n) {
        System.out.print(render(which, n));
    }

    String render(int[] which, int n) {
        StringBuilder out = new StringBuilder();
        List<Integer> ok = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            boolean any = false;
            for (int k : which) if (!Double.isNaN(values[i][k])) { any = true; break; }
            if (any) ok.add(i);
        }
        if (ok.isEmpty()) return "  (no values)\n";
        int total = ok.size();
        if (ok.size() > n) ok = ok.subList(ok.size() - n, ok.size());
        int nr = ok.size(), nc = which.length;
        // date labels: "Jan 2026" for monthly data; the sheet's label when it is not a plain date
        String[] per = new String[nr];
        boolean monthly = false;
        if (nr > 1) {
            boolean allDates = true;
            for (int i : ok) if (dates[i] == null) { allDates = false; break; }
            if (allDates) {
                long[] gaps = new long[nr - 1];
                for (int i = 1; i < nr; i++) gaps[i - 1] = ChronoUnit.DAYS.between(dates[ok.get(i - 1)], dates[ok.get(i)]);
                Arrays.sort(gaps);
                double med = gaps.length % 2 == 1 ? gaps[gaps.length / 2] : (gaps[gaps.length / 2 - 1] + gaps[gaps.length / 2]) / 2.0;
                monthly = med >= 27 && med <= 32;
            }
        }
        for (int i = 0; i < nr; i++) {
            int r = ok.get(i);
            LocalDate d = dates[r];
            String s = d == null ? "" : monthly ? MON3[d.getMonthValue() - 1] + " " + d.getYear() : MacroZM.datestr(d);
            if (s.isEmpty() || (!periods[r].equals(MacroZM.datestr(d)) && !periods[r].isEmpty())) s = periods[r];
            per[i] = ascii(s);
        }
        // numbers with a common number of decimals per column
        String[][] S = new String[nr][nc];
        for (int j = 0; j < nc; j++) {
            double mx = 0; boolean any = false;
            for (int i : ok) { double v = values[i][which[j]]; if (!Double.isNaN(v)) { mx = Math.max(mx, Math.abs(v)); any = true; } }
            int dec;
            if (!any) dec = 2;
            else if (mx >= 1e5) dec = 0;
            else {
                dec = 4;
                for (int dd = 0; dd <= 4; dd++) {
                    double worst = 0, p = Math.pow(10, dd);
                    for (int i : ok) { double v = values[i][which[j]]; if (!Double.isNaN(v)) worst = Math.max(worst, Math.abs(Math.abs(v) * p - Math.rint(Math.abs(v) * p))); }
                    if (worst < 1e-6 * Math.max(1, p)) { dec = dd; break; }
                }
                if (mx >= 100) dec = Math.min(dec, 2);
            }
            for (int i = 0; i < nr; i++) {
                double v = values[ok.get(i)][which[j]];
                S[i][j] = Double.isNaN(v) ? "" : dec == 0 ? String.format(Locale.ROOT, "%,.0f", v) : String.format(Locale.ROOT, "%." + dec + "f", v);
            }
        }
        // group headers: neighbouring series sharing the first words of their names get one header over the group
        String[] labs = new String[nc];
        for (int j = 0; j < nc; j++) labs[j] = ascii(labels[which[j]]);
        int[] grp = new int[nc];
        String[] shortName = groups(labs, grp);
        int wmax = 12;
        int[] width = new int[nc];
        List<List<String>> hl = new ArrayList<>();
        int nh = 1;
        for (int j = 0; j < nc; j++) {
            int w = Math.max(7, Math.min(shortName[j].length(), wmax));
            for (int i = 0; i < nr; i++) w = Math.max(w, S[i][j].length());
            List<String> h = wrap(shortName[j], Math.max(w, wmax));
            if (h.size() > 4) h = h.subList(h.size() - 4, h.size());
            for (String x : h) w = Math.max(w, x.length());
            width[j] = w;
            hl.add(h);
            nh = Math.max(nh, h.size());
        }
        // widen groups so their header fits on one line
        for (int j = 0; j < nc; ) {
            int e = j;
            while (e + 1 < nc && grp[e + 1] == grp[j]) e++;
            if (e > j) {
                String gname = groupName(labs[j], shortName[j]);
                int have = 0;
                for (int q = j; q <= e; q++) have += width[q];
                have += 2 * (e - j);
                int need = gname.length() + 2 - have;
                if (need > 0) {
                    int m = e - j + 1;
                    for (int q = j; q <= e; q++) width[q] += need / m;
                    for (int q = j; q < j + need % m; q++) width[q]++;
                }
            }
            j = e + 1;
        }
        int dw = 10;
        for (String p : per) dw = Math.max(dw, p.length());
        out.append('\n').append("  ").append(ascii(sheet)).append('\n');
        boolean grouped = false;
        for (int j = 1; j < nc; j++) if (grp[j] == grp[j - 1]) grouped = true;
        if (grouped) {
            StringBuilder line = new StringBuilder("  ").append(" ".repeat(dw));
            for (int j = 0; j < nc; ) {
                int e = j;
                while (e + 1 < nc && grp[e + 1] == grp[j]) e++;
                int w = 0;
                for (int q = j; q <= e; q++) w += width[q];
                w += 2 * (e - j);
                if (e > j) {
                    String gname = groupName(labs[j], shortName[j]);
                    int a = Math.max((w - gname.length() - 2) / 2, 0), b = Math.max(w - gname.length() - 2 - a, 0);
                    String t = "_".repeat(a) + " " + gname + " " + "_".repeat(b);
                    if (t.length() > w) t = t.substring(0, w);
                    line.append("  ").append(t);
                } else line.append("  ").append(" ".repeat(w));
                j = e + 1;
            }
            out.append(line.toString().stripTrailing()).append('\n');
        }
        for (int r = 0; r < nh; r++) {
            StringBuilder line = new StringBuilder("  ").append(r == nh - 1 ? pad("date", dw, false) : " ".repeat(dw));
            for (int j = 0; j < nc; j++) {
                List<String> h = hl.get(j);
                int k = r - (nh - h.size());
                line.append("  ").append(pad(k >= 0 ? h.get(k) : "", width[j], true));
            }
            out.append(line).append('\n');
        }
        int total_w = dw;
        for (int w : width) total_w += w + 2;
        out.append("  ").append("-".repeat(total_w)).append('\n');
        for (int i = 0; i < nr; i++) {
            StringBuilder line = new StringBuilder("  ").append(pad(per[i], dw, false));
            for (int j = 0; j < nc; j++) line.append("  ").append(pad(S[i][j], width[j], true));
            out.append(line).append('\n');
        }
        if (nr < total) out.append("  (last ").append(nr).append(" periods; t.showAll(...) shows all ").append(total).append(")\n");
        return out.toString();
    }

    static final String[] MON3 = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

    private static String pad(String s, int w, boolean right) {
        if (s.length() >= w) return s;
        return right ? " ".repeat(w - s.length()) + s : s + " ".repeat(w - s.length());
    }

    /** Groups neighbouring names that share their first words; returns each name without the shared words. */
    private static String[] groups(String[] labs, int[] grp) {
        int nc = labs.length;
        String[][] W = new String[nc][];
        for (int j = 0; j < nc; j++) W[j] = labs[j].isBlank() ? new String[0] : labs[j].strip().split(" +");
        String[] shortName = labs.clone();
        int g = 0, j = 0;
        while (j < nc) {
            g++;
            int best = j, bestp = 0;
            for (int k = j + 1; k < nc; k++) {
                int p = commonPrefix(W[j], W[k]);
                for (int q = j + 1; q < k; q++) p = Math.min(p, commonPrefix(W[j], W[q]));
                if (p < 1 || p >= W[k].length || p >= W[j].length) break;
                best = k; bestp = p;
            }
            for (int q = j; q <= best; q++) grp[q] = g;
            if (best > j) for (int q = j; q <= best; q++) shortName[q] = String.join(" ", Arrays.copyOfRange(W[q], bestp, W[q].length));
            j = best + 1;
        }
        return shortName;
    }

    private static int commonPrefix(String[] a, String[] b) {
        int p = 0;
        while (p < Math.min(a.length, b.length) && a[p].equals(b[p])) p++;
        return p;
    }

    private static String groupName(String full, String shortName) {
        String g = full.substring(0, Math.max(0, full.length() - shortName.length())).strip();
        while (!g.isEmpty() && "-:,".indexOf(g.charAt(g.length() - 1)) >= 0) g = g.substring(0, g.length() - 1).strip();
        return g;
    }

    private static List<String> wrap(String s, int w) {
        List<String> h = new ArrayList<>();
        String cur = "";
        for (String word : s.strip().split(" +")) {
            if (word.isEmpty()) continue;
            if (cur.isEmpty()) cur = word;
            else if (cur.length() + 1 + word.length() <= w) cur = cur + " " + word;
            else { h.add(cur); cur = word; }
        }
        if (!cur.isEmpty()) h.add(cur);
        if (h.isEmpty()) h.add("");
        return h;
    }

    /** Plain ASCII for the console (other characters become '?'). */
    static String ascii(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (char c : Xlsx.clean(s).toCharArray()) b.append(c >= 32 && c < 127 ? c : '?');
        return b.toString();
    }

    static String fmt(double v) {
        if (Double.isNaN(v)) return "NaN";
        double a = Math.abs(v);
        return a >= 1e5 ? String.format(Locale.ROOT, "%,.0f", v) : a >= 100 ? String.format(Locale.ROOT, "%.2f", v) : String.format(Locale.ROOT, "%.4f", v);
    }

    // ------------------------------------------------------------------ charts

    private static final Color[] PAL = {new Color(65, 105, 225), new Color(178, 34, 34), new Color(34, 139, 34), new Color(255, 140, 0),
            new Color(128, 0, 128), new Color(0, 139, 139), new Color(218, 165, 32), new Color(102, 102, 102)};

    /** Plots the first 8 series over time and shows the chart. */
    public void plot() { Plot.show(chart(sheet, first(8))); }
    /** Plots the named series (part of a name is enough; several names allowed) over time. */
    public void plot(String... which) { Plot.show(chart(sheet, which.length == 0 ? first(8) : pick(which))); }
    /** Plots series chosen by number (from 1). */
    public void plot(int... which) { Plot.show(chart(sheet, which.length == 0 ? first(8) : pick(which))); }
    /** Plots one named series with your own chart title. */
    public void plotTitled(String title, String... which) { Plot.show(chart(title, which.length == 0 ? first(8) : pick(which))); }

    /** The chart without showing it (e.g. to save it with Plot.save(chart, "file.png")). */
    public XYChart chart(String title, String... which) { return chart(title, which.length == 0 ? first(8) : pick(which)); }

    private XYChart chart(String title, int[] which) {
        boolean useDates = true;
        for (LocalDate d : dates) if (d == null) { useDates = false; break; }
        LocalDate d0 = null, d1 = null;
        List<Integer> rowsWith = new ArrayList<>();
        for (int i = 0; i < values.length; i++)
            for (int k : which) if (!Double.isNaN(values[i][k])) { rowsWith.add(i); break; }
        if (rowsWith.isEmpty()) throw new IllegalArgumentException("plot: the chosen series have no values");
        if (useDates) { d0 = dates[rowsWith.get(0)]; d1 = dates[rowsWith.get(rowsWith.size() - 1)]; }
        String unit = "period number";
        int mode = 0;                         // 0 period number, 1 days, 2 months, 3 years
        if (useDates) {
            long span = ChronoUnit.DAYS.between(d0, d1);
            if (span <= 45) { mode = 1; unit = d0.getYear() == d1.getYear() ? "date (" + d1.getYear() + ")" : "date"; }
            else if (span <= 3 * 365) { mode = 2; unit = "month"; }
            else { mode = 3; unit = "year"; }
        }
        XYChart c = Plot.small(ascii(title), unit, "");
        var st = c.getStyler();
        st.setPlotGridLinesVisible(true);
        st.setPlotGridLinesColor(new Color(217, 217, 217));
        st.setPlotGridLinesStroke(new BasicStroke(0.6f));
        st.setYAxisDecimalPattern("#,##0.##");
        // x = epoch day (short spans) or decimal year, labelled as dates: ticks on whole years fall on 1 January
        final int md = mode;
        if (mode == 1) st.setXAxisTickLabelsFormattingFunction(x -> {
            LocalDate d = LocalDate.ofEpochDay(Math.round(x));
            return String.format("%02d %s", d.getDayOfMonth(), MON3[d.getMonthValue() - 1]);
        });
        else if (mode == 2) st.setXAxisTickLabelsFormattingFunction(x -> {      // x counts months from January 2000
            long m = (long) Math.floor(x + 1e-9);
            return MON3[(int) Math.floorMod(m, 12L)] + " " + (2000 + Math.floorDiv(m, 12L));
        });
        else if (mode == 3) st.setXAxisTickLabelsFormattingFunction(x ->      // never "": XChart sizes ticks from the end labels
                Math.abs(x - Math.rint(x)) < 1e-6 ? String.valueOf((long) Math.rint(x))
                        : MON3[fromDecYear(x + 1e-9).getMonthValue() - 1] + " " + (long) Math.floor(x + 1e-9));
        else st.setXAxisDecimalPattern("0");
        int col = 0;
        Set<String> used = new HashSet<>();
        double xmin = Double.POSITIVE_INFINITY, xmax = Double.NEGATIVE_INFINITY;
        for (int k : which) {
            List<Double> xd = new ArrayList<>(), ys = new ArrayList<>();
            for (int i = 0; i < values.length; i++) {
                if (Double.isNaN(values[i][k])) continue;
                double x = md == 1 ? dates[i].toEpochDay() : md == 2 ? monthX(dates[i]) : md == 3 ? MacroZM.decYear(dates[i]) : i + 1;
                xd.add(x);
                ys.add(values[i][k]);
                xmin = Math.min(xmin, x); xmax = Math.max(xmax, x);
            }
            String name = uniqueName(used, ascii(labels[k]));
            XYSeries s = c.addSeries(name, xd, ys);
            Color cc = PAL[col++ % PAL.length];
            s.setLineColor(cc);
            s.setMarkerColor(cc);
            s.setLineWidth(2f);
            s.setMarker(ys.size() <= 40 ? SeriesMarkers.CIRCLE : SeriesMarkers.NONE);
        }
        if (md == 1 && xmax > xmin) {         // whole-number x: an invisible series keeps XChart from a tick at every point
            XYSeries pad = c.addSeries(" ", new double[]{xmin - 0.25, xmax + 0.25}, new double[]{Double.NaN, Double.NaN});
            pad.setShowInLegend(false);
            pad.setMarker(SeriesMarkers.NONE);
            pad.setLineColor(new Color(0, 0, 0, 0));
        }
        st.setMarkerSize(6);
        Plot.compactLegend(c, Styler.LegendPosition.InsideNW);
        return c;
    }

    /** Months since January 2000, with the day as a fraction (1 March 2026 = 314.0). */
    static double monthX(LocalDate d) {
        return (d.getYear() - 2000) * 12.0 + (d.getMonthValue() - 1) + (d.getDayOfMonth() - 1) / (double) d.lengthOfMonth();
    }

    /** Decimal year back to a date (inverse of MacroZM.decYear). */
    static LocalDate fromDecYear(double x) {
        int y = (int) Math.floor(x);
        LocalDate d0 = LocalDate.of(y, 1, 1);
        int day = (int) Math.floor((x - y) * d0.lengthOfYear());
        return d0.plusDays(Math.max(0, Math.min(day, d0.lengthOfYear() - 1)));
    }

    private static String uniqueName(Set<String> used, String n) {
        String s = n.isEmpty() ? "series" : n;
        int k = 2;
        while (used.contains(s)) s = n + " (" + k++ + ")";
        used.add(s);
        return s;
    }

    // ------------------------------------------------------------------ export

    /** Saves the table as CSV: period, date, one column per series. */
    public void toCsv(String file) {
        StringBuilder b = new StringBuilder("period,date");
        for (String l : labels) b.append(",\"").append(l.replace("\"", "'")).append('"');
        b.append('\n');
        for (int i = 0; i < values.length; i++) {
            b.append('"').append(periods[i].replace("\"", "'")).append("\",").append(dates[i] == null ? "" : MacroZM.datestr(dates[i]));
            for (double v : values[i]) b.append(',').append(Double.isNaN(v) ? "" : (v == Math.rint(v) && Math.abs(v) < 1e15 ? String.valueOf((long) v) : String.valueOf(v)));
            b.append('\n');
        }
        try {
            Path p = Path.of(file).toAbsolutePath();
            if (p.getParent() != null) Files.createDirectories(p.getParent());
            Files.writeString(p, b.toString(), StandardCharsets.UTF_8);
            if (MacroZM.verbose) System.out.println("  saved " + values.length + " rows to " + p);
        } catch (IOException e) {
            throw new IllegalStateException("Could not write " + file + ": " + e.getMessage());
        }
    }

    /** A Tablesaw table: "date", "period", then one column per series (for regressions and the rest of NJava). */
    public Table table() {
        Table t = Table.create(ascii(sheet));
        t.addColumns(DateColumn.create("date", dates), StringColumn.create("period", periods));
        Set<String> used = new HashSet<>(List.of("date", "period"));
        for (int j = 0; j < labels.length; j++) {
            String n = ascii(labels[j]).strip();
            if (n.isEmpty()) n = "series " + (j + 1);
            String base = n;
            int k = 2;
            while (used.contains(n.toLowerCase(Locale.ROOT))) n = base + " (" + k++ + ")";
            used.add(n.toLowerCase(Locale.ROOT));
            double[] v = new double[values.length];
            for (int i = 0; i < v.length; i++) v[i] = values[i][j];
            t.addColumns(DoubleColumn.create(n, v));
        }
        return t;
    }

    @Override public String toString() {
        return "MzmTable \"" + ascii(sheet) + "\": " + periods.length + " periods"
                + (periods.length == 0 ? "" : " (" + ascii(periods[0]) + " to " + ascii(periods[periods.length - 1]) + ")")
                + ", " + labels.length + " series";
    }
}
