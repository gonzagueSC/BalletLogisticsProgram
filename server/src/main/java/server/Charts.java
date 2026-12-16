package server;

import java.util.List;
import java.util.Locale;

/**
 * Draws a View.Chart as SVG: thin bars (24px at most, 4px rounded tops, one baseline) or 2px lines with ringed markers on
 * a recessive hairline grid, or a grid of shaded cells for many rows. Colors come from CSS classes (series s1-s3, shades
 * q0-q6) so light and dark mode each use their own validated steps. Every column (or cell) carries its numbers for the
 * hover and keyboard readout (app.js); the page shows the same numbers as a table.
 */
final class Charts {

	private Charts () { }

	private static final int W = 760, TOP = 12, LEFT = 56, RIGHT = 12, AXIS = 34;

	static String svg ( View.Chart c ) {

		return c.kind().equals("grid") ? grid(c) : plot(c);

	}

	static String format ( String unit, double v ) {

		return switch ( unit ) {
			case "percent" -> Math.round(v) + "%";
			case "hours" -> (v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.US, "%.1f", v)) + (Math.abs(v - 1) < 1e-9 ? " hour" : " hours");
			case "money" -> Ledger.money(Math.round(v));
			default -> v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.US, "%.1f", v);
		};

	}

	/** Bars or a line on one axis. */
	private static String plot ( View.Chart c ) {

		int n = c.columns().size(), k = c.series().size(), h = 240, plotW = W - LEFT - RIGHT, plotH = h - TOP - AXIS, base = TOP + plotH;
		double max = 0;
		for ( View.Chart.Series s : c.series() ) for ( double v : s.values() ) max = Math.max(max, v);
		double top = c.unit().equals("percent") ? Math.max(20, nice(max)) : nice(max); // an empty percentage chart still reads on a sensible scale
		double band = (double) plotW / Math.max(1, n);
		StringBuilder svg = new StringBuilder("<svg class=\"chart-svg\" viewBox=\"0 0 " + W + " " + h + "\" role=\"img\" aria-label=\"" + esc(summary(c)) + "\">");
		for ( int i = 0; i <= 4; i++ ) { // the grid and its labels
			double y = base - plotH * i / 4.0, v = top * i / 4.0;
			svg.append("<line class=\"gridline\" x1=\"").append(LEFT).append("\" x2=\"").append(W - RIGHT).append("\" y1=\"").append(r(y)).append("\" y2=\"").append(r(y)).append("\"/>");
			svg.append("<text class=\"ax\" x=\"").append(LEFT - 8).append("\" y=\"").append(r(y + 4)).append("\" text-anchor=\"end\">").append(esc(tick(c.unit(), v))).append("</text>");
		}
		int every = Math.max(1, (int) Math.ceil(n / 12.0));
		for ( int i = 0; i < n; i++ ) if ( i % every == 0 )
			svg.append("<text class=\"ax\" x=\"").append(r(LEFT + band * (i + .5))).append("\" y=\"").append(base + 22).append("\" text-anchor=\"middle\">").append(esc(c.columns().get(i))).append("</text>");
		if ( c.kind().equals("line") ) {
			for ( int s = 0; s < k; s++ ) {
				StringBuilder path = new StringBuilder();
				for ( int i = 0; i < n; i++ ) path.append(i == 0 ? "M" : "L").append(r(LEFT + band * (i + .5))).append(",").append(r(base - plotH * c.series().get(s).values().get(i) / top));
				svg.append("<path class=\"line s").append(s + 1).append("\" d=\"").append(path).append("\"/>");
				for ( int i = 0; i < n; i++ )
					svg.append("<circle class=\"dot s").append(s + 1).append("\" cx=\"").append(r(LEFT + band * (i + .5))).append("\" cy=\"").append(r(base - plotH * c.series().get(s).values().get(i) / top)).append("\" r=\"4\"/>");
			}
		} else {
			double bar = Math.min(24, (band * .7 - 2 * (k - 1)) / k), group = bar * k + 2 * (k - 1);
			for ( int i = 0; i < n; i++ )
				for ( int s = 0; s < k; s++ ) {
					double v = c.series().get(s).values().get(i), bh = plotH * v / top, x = LEFT + band * i + (band - group) / 2 + s * (bar + 2);
					if ( bh <= 0 ) continue;
					double rad = Math.min(4, Math.min(bh, bar / 2)), y = base - bh;
					svg.append("<path class=\"bar s").append(s + 1).append("\" d=\"M").append(r(x)).append(",").append(base).append("V").append(r(y + rad)).append("Q").append(r(x)).append(",").append(r(y)).append(" ")
						   .append(r(x + rad)).append(",").append(r(y)).append("H").append(r(x + bar - rad)).append("Q").append(r(x + bar)).append(",").append(r(y)).append(" ").append(r(x + bar)).append(",").append(r(y + rad))
						   .append("V").append(base).append("Z\"/>");
				}
		}
		svg.append("<line class=\"baseline\" x1=\"").append(LEFT).append("\" x2=\"").append(W - RIGHT).append("\" y1=\"").append(base).append("\" y2=\"").append(base).append("\"/>");
		for ( int i = 0; i < n; i++ ) { // each column's hit area: hover or focus reads every series there
			StringBuilder tip = new StringBuilder(c.columns().get(i));
			for ( View.Chart.Series s : c.series() ) tip.append("|").append(s.name()).append(": ").append(format(c.unit(), s.values().get(i)));
			svg.append("<rect class=\"hit\" tabindex=\"0\" x=\"").append(r(LEFT + band * i)).append("\" y=\"").append(TOP).append("\" width=\"").append(r(band)).append("\" height=\"").append(plotH)
				   .append("\" data-tip=\"").append(esc(tip.toString())).append("\" aria-label=\"").append(esc(tip.toString().replace("|", ", "))).append("\"/>");
		}
		return svg.append("</svg>").toString();

	}

	/** Each series a row of cells shaded light to dark by value (one hue), for when there are too many rows for lines. */
	private static String grid ( View.Chart c ) {

		int n = c.columns().size(), rows = c.series().size(), cell = 30, left = 150, top = 8, h = top + rows * (cell + 2) + AXIS;
		double max = 0;
		for ( View.Chart.Series s : c.series() ) for ( double v : s.values() ) max = Math.max(max, v);
		double w = Math.min(64, (double) (W - left - RIGHT) / Math.max(1, n)); // a few columns stay cell-sized instead of stretching
		StringBuilder svg = new StringBuilder("<svg class=\"chart-svg\" viewBox=\"0 0 " + W + " " + h + "\" role=\"img\" aria-label=\"" + esc(summary(c)) + "\">");
		for ( int row = 0; row < rows; row++ ) {
			View.Chart.Series s = c.series().get(row);
			double y = top + row * (cell + 2);
			svg.append("<text class=\"ax\" x=\"").append(left - 10).append("\" y=\"").append(r(y + cell / 2.0 + 5)).append("\" text-anchor=\"end\">").append(esc(s.name())).append("</text>");
			for ( int i = 0; i < n; i++ ) {
				double v = s.values().get(i);
				int shade = max <= 0 ? 0 : (int) Math.round(v / max * 6);
				String tip = s.name() + ", " + c.columns().get(i) + "|" + format(c.unit(), v);
				svg.append("<rect class=\"cell q").append(shade).append("\" tabindex=\"0\" rx=\"3\" x=\"").append(r(left + i * w + 1)).append("\" y=\"").append(r(y)).append("\" width=\"").append(r(w - 2)).append("\" height=\"").append(cell)
					   .append("\" data-tip=\"").append(esc(tip)).append("\" aria-label=\"").append(esc(tip.replace("|", ": "))).append("\"/>");
			}
		}
		int every = Math.max(1, (int) Math.ceil(n / 14.0));
		for ( int i = 0; i < n; i++ ) if ( i % every == 0 )
			svg.append("<text class=\"ax\" x=\"").append(r(left + w * (i + .5))).append("\" y=\"").append(top + rows * (cell + 2) + 20).append("\" text-anchor=\"middle\">").append(esc(c.columns().get(i))).append("</text>");
		return svg.append("</svg>").toString();

	}

	/** The top of the axis: the next 1, 2 or 5 times a power of ten (at least 4, so a quiet week still has a scale). */
	static double nice ( double max ) {

		if ( max <= 4 ) return 4;
		double p = Math.pow(10, Math.floor(Math.log10(max))), f = max / p;
		return (f <= 1 ? 1 : f <= 2 ? 2 : f <= 5 ? 5 : 10) * p;

	}

	private static String tick ( String unit, double v ) {

		return switch ( unit ) {
			case "percent" -> Math.round(v) + "%";
			case "money" -> Zones.symbol() + (v >= 100_000 ? Math.round(v / 100_000) + "k" : String.valueOf(Math.round(v / 100)));
			default -> v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.US, "%.1f", v);
		};

	}

	private static String summary ( View.Chart c ) {

		StringBuilder s = new StringBuilder();
		for ( View.Chart.Series series : c.series() ) {
			double total = series.values().stream().mapToDouble(Double::doubleValue).sum();
			if ( s.length() > 0 ) s.append("; ");
			s.append(series.name()).append(c.unit().equals("percent") ? "" : ", " + format(c.unit(), total) + " in all");
		}
		return s + ". The numbers are in the table below.";

	}

	private static String r ( double v ) { return String.format(Locale.US, "%.1f", v); }

	static String esc ( String s ) {

		return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");

	}

	static List<Double> zeros ( int n ) { return new java.util.ArrayList<>(java.util.Collections.nCopies(n, 0.0)); }

}
