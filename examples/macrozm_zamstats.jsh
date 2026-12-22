// =====================================================================
// MacroZM in NJava: Zambia Statistics Agency (ZamStats) data, step by step
// GDP (quarterly and annual), expenditure shares, trade and copper,
// with Bank of Zambia copper prices for comparison.
// Paste the whole file into the NJava Workbench console.
// Needs the internet (www.zamstats.gov.zm, www.boz.zm); files are kept in ~/.njava/macrozm.
// =====================================================================

// ===== Step 1. What ZamStats data do the shortcuts reach?
MacroZM.zamstats();

// ===== Step 2. All GDP spreadsheets ZamStats has published (newest upload first)
MzmFiles gdpFiles = MacroZM.zsfiles("gdp");

// ===== Step 3. Quarterly real GDP (constant 2010 prices) and its growth
String[] qSheets = MacroZM.zamstatsSheets("qgdp");
MzmTable q = MacroZM.zamstats("qgdp", "constant");
MzmTable.Series gdp = q.series("GDP at market prices");
System.out.println(String.format("Real GDP %s: K%,.0f million (2010 prices)", gdp.lastPeriod(), gdp.last()));
MzmTable qg = q.select("GDP at market prices").pctChange(4).rename("Real GDP growth (% yoy)");
qg.show();
qg.range("2015", "").plot();

// ===== Step 4. Annual real GDP growth
MzmTable g = MacroZM.zamstats("gdp", "constant");
MzmTable ag = g.select("GDP at market prices").pctChange(1).rename("Real GDP growth (%)");
ag.show();
ag.plot();

// ===== Step 5. Which sectors make the economy? Shares of value added, latest year
String[] sectors = {"Crop and animal", "Mining of metal ores", "Manufacture of food", "Construction",
                    "Wholesale and retail", "Financial", "Education"};
double gva = g.series("Gross value added").last();
System.out.println("\nShares of real value added in " + g.series("Gross value added").lastPeriod() + " (%)");
for (String s : sectors) { MzmTable.Series x = g.series(s); System.out.println(String.format("  %-70s %6.1f", x.name, 100 * x.last() / gva)); }
g.range("2010", "").plot("Mining of metal ores", "Crop and animal", "Construction", "Wholesale and retail");

// ===== Step 6. GDP by expenditure (current prices): consumption, investment, net exports
MzmTable e = MacroZM.zamstats("gdp", "expenditure");
double y = e.series("GDP at Purchasers").last();
String yr = e.series("GDP at Purchasers").lastPeriod();
System.out.println("\nGDP by expenditure, " + yr + " (% of GDP)");
for (String s : new String[]{"Final Consumption", "Households", "Government", "Gross Capital Formation", "Net Export", "Exports of Goods and Services", "Import of Goods and Services"})
    System.out.println(String.format("  %-45s %6.1f", e.series(s).name, 100 * e.series(s).last() / y));

// ===== Step 7. Merchandise trade since 1964 (K million)
MzmTable tr = MacroZM.zamstats("trade");
tr.range("2000", "").show("Total Exports", "Imports", "Trade Balance");
tr.range("1990", "").plot("Total Exports", "Imports", "Trade Balance");

// ===== Step 8. Copper: monthly production (ZamStats) and the LME price (BoZ)
MzmTable cu = MacroZM.zamstats("copper monthly");
MzmTable price = MacroZM.fortnightly("Commodity Prices").select("Copper").monthly();
MzmTable both = MzmTable.merge(cu, price).rename("Copper production (tonnes)", "LME copper price (US$/tonne)");
both.show();
double[] prod = both.column(1), lme = both.column(2);
double r = new org.hipparchus.stat.correlation.PearsonsCorrelation().correlation(prod, lme);
System.out.println(String.format("Correlation of monthly production and price, %s to %s: %.3f",
    both.periods[0], both.periods[both.periods.length - 1], r));
cu.plot();

// ===== Step 9. Yearly copper production 1994-2022
MzmTable cy = MacroZM.zamstats("copper");
cy.plot();

// ===== Step 10. A sheet without a time axis: look at the raw cells
String prov = MacroZM.zamstatsFile("provincial gdp");
Xlsx.Sheet p24 = MacroZM.readXlsx(prov, "PGDP 2024");
p24.print(14, 6);

// ===== Step 11. The Scilab names work too
MzmTable q2 = mzm_zamstats("qgdp", "current");
mzm_show(q2, "GDP at market prices");
