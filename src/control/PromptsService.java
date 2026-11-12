package control;

import Core.ComposedObjects.Prompt;

import javax.swing.*;
import java.awt.*;

import static Core.Utilities.SwingConstants.*;

public class PromptsService {

	public static void FailurePrompt(String s) {

		Prompt.show(Main.frame, s, ERROR);

	}

	public static void FailurePrompt(String s, Window owner) {

		Prompt.show(owner, s, ERROR);

	}

	public static void SuccessPrompt(String s) {

		Prompt.show(Main.frame, s, SUCCESS);

	}

	public static void SuccessPrompt(String s, Window owner) {

		Prompt.show(owner, s, SUCCESS);

	}

	public static void DataPrompt(String s) {

		Prompt.show(Main.frame, s, INFO);

	}

}
