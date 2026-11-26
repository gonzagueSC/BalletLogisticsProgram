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

	public Router(CardLayout cardLayout, JPanel deckPanel, ViewFactory viewFactory) {

		this.cardLayout = cardLayout;
		this.deckPanel = deckPanel;
		this.viewFactory = viewFactory;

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

		viewFactory.load(viewName, false);

	}

	public void showDynamicView(String viewName, String... params) {

		viewFactory.load(viewName, true, params);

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
