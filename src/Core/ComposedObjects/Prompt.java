package Core.ComposedObjects;

import Core.Swing.Dialog;
import Core.Swing.Label;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Swing.*;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme;

import java.awt.*;

import static Core.Utilities.SwingConstants.*;

public class Prompt extends Dialog {
	
	public Prompt ( UIComponent<?> parent, String title, String text, String type) {
		
		View prompt = generatePromptView(text, type);
		
		super(parent, title, prompt);
		
	}
	
	public static View generatePromptView(String text, String type) {
	
		Color textColor = switch (type) {
			
			case WARNING -> Theme.WARNING;
			case ERROR -> Theme.DANGER;
			case INFO -> Theme.TEXT;
			case SUCCESS -> Theme.SUCCESS;
			default -> Theme.TEXT_DARK;
			
		};
		
		View prompt = new View(null, new int[]{ 1 }, new int[]{ 1 });
		
		prompt.setSize(600, 300);
		
		Label promptText = new Label(prompt, 100, 50);
		
		promptText.setText(text);
		
		promptText.setInteriorPos(10, 5);
		promptText.setSize(80, 40);
		
		try {
			prompt.add(promptText, 1, 1);
			prompt.Update();
		}  catch (AppWarning e) {
			
			e.printStackTrace();
		
		}
		
		return prompt;
	
	}
	
}
