package control;

import java.awt.*;
import java.util.Arrays;
import java.util.stream.Stream;

import javax.swing.JPanel;

import Core.Swing.UIComponent;

public class Router {

	private final CardLayout cardLayout;
	private final JPanel deckPanel;
	private final ViewFactory viewFactory;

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

	public void displayView(String viewName) {

		cardLayout.show(deckPanel, viewName);

	}

	public void setViewToPanel(String viewName, Object View) {

		Component card = (View instanceof UIComponent<?> newView) ? newView.getComponent() : (Component) View;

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
