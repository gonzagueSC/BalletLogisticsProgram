package server;

import io.javalin.http.Context;

import java.util.ArrayList;
import java.util.List;

/** The operator's revenue calculator (/ops/revenue): what a made-up number of closed studios of an average size would bring in. Saves nothing. */
final class RevenuePages {

	private RevenuePages () { }

	static final String PANEL = "/ops/revenue";
	private static final String FOUNDING = "Founding 10% off", LOYALTY = "Loyalty discount", FEES = "Card fees";
	private static final int FOUNDING_PERCENT = 10, MOST_PERCENT = 20;

	/** The figures, in dollars. */
	record Year( double list, double discounts, double fees, double firstMonth, double laterMonth ) {

		double kept () { return list - discounts - fees; }

	}

	/**
	 * The price a group of studios averaging this many students would pay per studio: each plan's price sits at the middle
	 * of its size range, with a straight line between them, since studios around an average fall on both sides of a step.
	 */
	static double blended ( double students ) {

		int[][] tiers = BillingPages.TIERS;
		double below = 0, x = 0, y = 0;
		for ( int i = 0; i < tiers.length; i++ ) {
			double middle = i < tiers.length - 1 ? (below + tiers[i][0]) / 2 : below + (below - tiers[i - 2][0]) / 2; // the last plan has no upper end: half the range before it
			if ( students <= middle ) return i == 0 ? tiers[0][1] : y + (tiers[i][1] - y) * (students - x) / (middle - x);
			x = middle;
			y = tiers[i][1];
			below = tiers[i][0];
		}
		return y;

	}

	/** A year from the month they all join, each studio paying monthly by card. */
	static Year year ( int closed, double students, int campuses, boolean founding, boolean loyalty, double feePercent, double feeFixed ) {

		double month = closed * blended(students) + campuses * BillingPages.CAMPUS, discounts = 0, fees = 0, first = 0;
		for ( int payment = 0; payment < 12; payment++ ) {
			double off = month * percent(payment, founding, loyalty) / 100, fee = month == 0 ? 0 : (month - off) * feePercent / 100 + closed * feeFixed;
			discounts += off;
			fees += fee;
			if ( payment == 0 ) first = month - off - fee;
		}
		double off = month * percent(120, founding, loyalty) / 100;
		return new Year(month * 12, discounts, fees, first, month - off - (month == 0 ? 0 : (month - off) * feePercent / 100 + closed * feeFixed));

	}

	/** Off the payment'th renewal (0 is the first payment), together never past 20%. */
	private static int percent ( int payment, boolean founding, boolean loyalty ) {

		return Math.min(MOST_PERCENT, (founding ? FOUNDING_PERCENT : 0) + (loyalty ? BillingPages.loyaltyPercent(payment) : 0));

	}

	static void register ( Web.Site site ) {

		site.config().routes.get(PANEL, ctx -> {
			if ( ReportPages.operator(site, ctx) ) page(ctx);
		});

	}

	private static void page ( Context ctx ) {

		boolean asked = ctx.queryParam("closed") != null;
		String closed = sent(ctx, "closed", "10"), students = sent(ctx, "students", "175"), campuses = sent(ctx, "campuses", "0"), percent = sent(ctx, "percent", "2.9"), fixed = sent(ctx, "fixed", "0.30");
		List<String> off = asked ? ctx.queryParams("off") : List.of(FOUNDING, LOYALTY, FEES);
		String problem = !closed.matches("\\d{1,5}") ? "Enter the closed studios as a whole number, like 25." : !students.matches("[1-9]\\d{0,4}") ? "Enter the average students as a whole number, like 175."
			   : !campuses.matches("\\d{1,5}") ? "Enter the extra campuses as a whole number, or 0." : !percent.matches("\\d{1,2}(\\.\\d{1,2})?") || !fixed.matches("\\d(\\.\\d{1,2})?")
			   ? "Enter the card fee as a percent and an amount, like 2.9 and 0.30." : null;
		ctx.attribute(Web.FRAME, ReportPages.frame(ctx, "operator"));
		View view = new View("Revenue Calculator", "/ops");
		if ( problem != null ) view.add(View.Block.note(null, problem, List.of()));
		view.add(new View.Block(null, "Try a number of closed studios. Nothing here is saved.", List.of(), List.of(), List.of(
			   new View.Filter("closed", "Closed studios", closed, null), new View.Filter("students", "Average students per studio", students, null),
			   new View.Filter("campuses", "Extra campuses, all studios together", campuses, null), new View.Filter("off", "Take off", String.join("\n", off), List.of(FOUNDING, LOYALTY, FEES), "checks"),
			   new View.Filter("percent", "Card fee, percent", percent, null), new View.Filter("fixed", "Card fee, dollars per payment", fixed, null)), null, null));
		if ( problem == null ) results(view, Integer.parseInt(closed), Integer.parseInt(students), Integer.parseInt(campuses), off, Double.parseDouble(percent), Double.parseDouble(fixed));
		Web.render(ctx, view);

	}

	private static void results ( View view, int closed, int students, int campuses, List<String> off, double percent, double fixed ) {

		boolean founding = off.contains(FOUNDING), loyalty = off.contains(LOYALTY), fees = off.contains(FEES);
		Year y = year(closed, students, campuses, founding, loyalty, fees ? percent : 0, fees ? fixed : 0);
		view.add(View.Block.facts("Each studio a month", List.of(new View.Fact("Mixed price at an average of " + students, Web.money(blended(students))),
			   new View.Fact("Plan price at exactly " + students, Web.money(BillingPages.monthly(students)))), List.of()));
		view.add(View.Block.facts("All " + closed + " studios a month", List.of(new View.Fact("List price", Web.money(y.list() / 12)), new View.Fact("You keep, first month", Web.money(y.firstMonth())),
			   new View.Fact("You keep, once discounts stop growing", Web.money(y.laterMonth()))), List.of()));
		List<View.Fact> year = new ArrayList<>(List.of(new View.Fact("List price", Web.money(y.list()))));
		if ( founding || loyalty ) year.add(new View.Fact("Discounts", Web.money(-y.discounts())));
		if ( fees ) year.add(new View.Fact("Card fees", Web.money(-y.fees())));
		year.add(new View.Fact("You keep", Web.money(y.kept())));
		view.add(View.Block.facts("First 12 months", year, List.of()));
		view.add(View.Block.note("How it's worked out", "The mixed price blends the two nearest plans, because studios around an average fall on both sides of a price step. "
			   + "Every studio joins in the same month, stays all year and pays monthly by card. Loyalty is 2% more for each full quarter; with the founding discount it stops at " + MOST_PERCENT
			   + "%. Taxes and running costs aren't included.", List.of()));

	}

	private static String sent ( Context ctx, String name, String usual ) { return ctx.queryParam(name) == null ? usual : ctx.queryParam(name).strip(); }

}
