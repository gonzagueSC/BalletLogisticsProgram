package control;

import java.awt.*;
import java.util.Arrays;
import java.util.stream.Stream;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import Core.Swing.UIComponent;

public class Router {

	private final CardLayout cardLayout;
	private final JPanel deckPanel;
	private final ViewFactory viewFactory;
	private final java.util.Map<String, Component> cards = new java.util.HashMap<>();
	private String pending;

	/** One screen as it was opened: params null means it was shown as it was left. */
	private record Step( String view, String[] params ) { }

	/** The screens behind this one, most recent first; the main menu is always at the bottom. */
	private final java.util.Deque<Step> stack = new java.util.ArrayDeque<>();
	private boolean restoring, replace;
	private static final int MOST_STEPS = 50; // shortcut: the oldest steps fall off past this, which only matters after very long wanders

	public Router(CardLayout cardLayout, JPanel deckPanel, ViewFactory viewFactory) {

		this.cardLayout = cardLayout;
		this.deckPanel = deckPanel;
		this.viewFactory = viewFactory;
		Core.ComposedObjects.Screen.stepBack = this::back; // every Back button tries the stack before its own target

	}

	public void go(Payload payload) {

		switch ( payload ) {

			case Payload.Show show -> showView(show.view());
			case Payload.Load load -> showDynamicView(load.view(), load.params());
			case Payload.Run run -> run.action().run();
			case Payload.Guarded guarded -> { if ( Session.require(guarded.permission()) ) go(guarded.then()); }

		}

	}

	/** Lets a component that only takes a Runnable carry a payload. */
	public static Runnable to(Payload payload) {

		return () -> Main.Router.go(payload);

	}

	public void showView(String viewName) {

		record(new Step(viewName, null));
		viewFactory.load(viewName, false);

	}

	public void showDynamicView(String viewName, String... params) {

		record(new Step(viewName, params));
		viewFactory.load(viewName, true, params);

	}

	/**
	 * Remembers the screen just opened. The main menu starts the stack over (logging out lands there); opening the
	 * screen already on top (another sidebar section, the next page) replaces it rather than adding a step.
	 */
	private void record ( Step step ) {

		if ( restoring ) return;
		if ( ViewConstants.MAIN_MENU.equals(step.view()) ) stack.clear();
		else if ( replace && !stack.isEmpty() ) stack.pop();
		if ( !stack.isEmpty() && stack.peek().view().equals(step.view()) ) stack.pop();
		stack.push(step);
		while ( stack.size() > MOST_STEPS ) stack.removeLast();

	}

	/** The screen on top changed what it shows without navigating (a sidebar section); Back should return to that. */
	public void rememberParams ( String... params ) {

		if ( !stack.isEmpty() ) stack.push(new Step(stack.pop().view(), params));

	}

	/** Runs work (a form's save) so that any screen it opens takes the current screen's place instead of going on top. */
	public boolean replacing ( java.util.function.BooleanSupplier work ) {

		replace = true;
		try {
			return work.getAsBoolean();
		} finally {
			replace = false;
		}

	}

	/** Returns to the previous screen as it was opened (same student, same page); false when nothing is behind this one. */
	public boolean back () {

		if ( stack.size() < 2 ) return false;
		stack.pop();
		Step previous = stack.peek();
		restoring = true;
		try {
			if ( previous.params() == null ) viewFactory.load(previous.view(), false);
			else viewFactory.load(previous.view(), true, previous.params());
		} finally {
			restoring = false;
		}
		return true;

	}

	public void showStudentDirectoryView(int page, String[] filters) {

		showDynamicView(ViewConstants.STUDENT_DIRECTORY_VIEW,
			   Stream.concat(Stream.of(String.valueOf(page)), Arrays.stream(filters)).toArray(String[]::new));

	}

	/**
	 * Lays the new screen out behind the one on view, and only then swaps them and paints the new one in the same
	 * step, so the window never shows a blank or half-built screen in between.
	 */
	public void displayView(String viewName) {

		Component next = cards.get(viewName);
		Component current = Arrays.stream(deckPanel.getComponents()).filter(Component::isVisible).findFirst().orElse(null);

		if ( next == null || current == null || next == current ) {

			cardLayout.show(deckPanel, viewName);
			return;

		}

		pending = viewName;
		deckPanel.setComponentZOrder(next, deckPanel.getComponentCount() - 1);
		next.setVisible(true);
		deckPanel.validate();

		// first hop: its resize events lay it out; second hop: after any re-layout they asked for
		SwingUtilities.invokeLater(() -> SwingUtilities.invokeLater(() -> {

			if ( !viewName.equals(pending) ) return; // a later switch took over

			for ( Component card : deckPanel.getComponents() ) if ( card != next ) card.setVisible(false);
			cardLayout.show(deckPanel, viewName); // keeps CardLayout's idea of the current card in step
			deckPanel.paintImmediately(0, 0, deckPanel.getWidth(), deckPanel.getHeight());

		}));

	}

	public void setViewToPanel(String viewName, Object View) {

		Component card = (View instanceof UIComponent<?> newView) ? newView.getComponent() : (Component) View;

		cards.put(viewName, card);
		deckPanel.add(viewName, card);

	}

	public Runnable currentBackAction() {

		for (Component card : deckPanel.getComponents()) {

			if (card.isVisible() && card instanceof javax.swing.JComponent screen
					&& screen.getClientProperty(Core.ComposedObjects.Screen.BACK_ACTION) instanceof Runnable back) {

				return back;

			}

		}

		return null;

	}

	public void showLoadingScreen() {

		cardLayout.show(deckPanel, ViewConstants.LOADING_SCREEN);

	}

}
