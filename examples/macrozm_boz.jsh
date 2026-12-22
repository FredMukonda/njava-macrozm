// =====================================================================
// MacroZM in NJava: Bank of Zambia statistics, step by step
// (Java version of the Scilab toolbox macrozm)
// Paste the whole file into the NJava Workbench console, or run one step at a time.
// Needs the internet (www.boz.zm). Files are kept in ~/.njava/macrozm,
// so the second run is fast and works from the cache.
// =====================================================================

// ===== Step 1. Settings: where downloaded files are kept
MacroZM.config();
MacroZM.trace(false);     // true also prints download addresses

// ===== Step 2. What does the Bank of Zambia publish?
MacroZM.categories();

// ===== Step 3. Files of one category, newest first (part of the name is enough)
MzmFiles rel = MacroZM.releases("Balance of Payment");
System.out.println("Newest file: " + rel.get(1).filename() + " (" + rel.get(1).date() + ")");

// ===== Step 4. Latest fortnightly highlights (text)
MacroZM.highlights();

// ===== Step 5. Daily average exchange rates (Markets page), archived locally
// The website shows only the last days; every call adds them to
// ~/.njava/macrozm/boz_average_exchange_rates.csv, so run it regularly.
MzmTable fxd = MacroZM.avgrates();
MzmTable fxall = MacroZM.avgrates("all");
fxall.show("USD");
fxd.range("2026-12-07", "2026-12-15").show("pound", "euro");

// ===== Step 6. The fortnightly time-series workbook: list its sheets
String[] sheets = MacroZM.fortnightly();

// ===== Step 7. Kwacha / US dollar exchange rate
MzmTable fx = MacroZM.fortnightly("K-USD Exchange Rates");
fx.show("mid-rate");
MzmTable.Series mid = fx.series("Bank of Zambia Rates Mid-rate");
System.out.println(String.format("Latest BoZ mid-rate: K%.4f per US$ on %s", mid.last(), mid.lastDate()));
fx.range("2020", "").plot("Bank of Zambia Rates Mid-rate", "Bureau Rates Mid-rate");

// ===== Step 8. Inflation (CPI, annual and monthly rates)
MzmTable cpi = MacroZM.fortnightly("Inflation");
cpi.show("Annual Inflation");
cpi.range("2015", "").plot("Annual Inflation Rates (%) Total", "Annual Inflation Rates (%) Food", "Annual Inflation Rates (%) Non Food");

// ===== Step 9. Treasury bill yields and the real interest rate
MzmTable tb = MacroZM.fortnightly("T-bill");
tb.show("91 days", "182 days", "364 days");
MzmTable tbm = tb.select("364 days").monthly();          // fortnightly auctions -> monthly averages
MzmTable inf = cpi.select("Annual Inflation Rates (%) Total");
MzmTable real = MzmTable.merge(tbm, inf).rename("364-day T-bill yield", "Annual inflation");
double[] yld = real.column("364-day"), pi = real.column("inflation");
System.out.println(String.format("Real 364-day T-bill rate in %s: %.2f%% (yield %.2f%% minus inflation %.2f%%)",
    real.periods[real.periods.length - 1], yld[yld.length - 1] - pi[pi.length - 1], yld[yld.length - 1], pi[pi.length - 1]));
real.range("2015", "").plot();

// ===== Step 10. Exchange-rate pass-through: does depreciation feed inflation?
// Monthly average mid-rate -> annual depreciation (%), then
// inflation_t = a + b * depreciation_(t-6) + c * inflation_(t-1)
MzmTable dep = fx.select("Bank of Zambia Rates Mid-rate").monthly().pctChange(12).rename("Depreciation (% yoy)");
MzmTable pt = MzmTable.merge(dep, inf.rename("Inflation (% yoy)")).range("2012", "");
pt.show();
double[] d = pt.column(1), p = pt.column(2);
int L = 6, n = p.length - L;
double[] y = new double[n], dLag = new double[n], pLag = new double[n];
for (int t = L; t < p.length; t++) { y[t - L] = p[t]; dLag[t - L] = d[t - L]; pLag[t - L] = p[t - 1]; }
Ols pass = Ols.fit("inflation", y, new String[]{"depreciation(-6)", "inflation(-1)"}, dLag, pLag);
pass.summary();
System.out.println(String.format("Long-run pass-through: %.3f (a 10%% depreciation adds %.1f points to inflation)",
    pass.beta[1] / (1 - pass.beta[2]), 10 * pass.beta[1] / (1 - pass.beta[2])));
pt.plot();

// ===== Step 11. Quarterly balance of payments (periods across columns in the sheet)
MzmTable bop = MacroZM.get("Balance of Payment", "", "BPM6 Analytical Quarterly");
MzmTable.Series ca = bop.series("current account");
System.out.println(String.format("Current account %s: US$ %.1f million", ca.lastPeriod(), ca.last()));
bop.range("2015", "").show("A. Current", "Goods: exports f.o.b. - Copper", "Goods: imports");
bop.range("2015", "").plot("A. Current Account, n.i.e.", "Balance on goods", "Goods: exports f.o.b. - Copper");

// ===== Step 12. Search all categories and save your data
MzmFiles iip = MacroZM.search("investment position");
fx.select("Bank of Zambia Rates Mid-rate").monthly().toCsv(System.getProperty("user.home") + "/kusd_monthly.csv");
Table kusd = fx.monthly().table();          // a Tablesaw table for the rest of NJava
System.out.println(kusd.shape());
