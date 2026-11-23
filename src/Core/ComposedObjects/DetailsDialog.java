package Core.ComposedObjects;

import Core.Utilities.AppError;

import Core.Swing.Button;
import Core.Swing.Dialog;
import Core.Swing.Icons;
import Core.Swing.Label;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import java.awt.*;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

public class DetailsDialog extends Dialog {

	public DetailsDialog ( Window owner, String title, LinkedHashMap<String, String> details ) {

		View content = buildContent(title, details);

		super(owner, title, content, DEFAULT_WIDTH, DEFAULT_HEIGHT);

		Button close = new Button(content, "Close", ButtonStyle.NAVIGATION);
		close.setIcon(Icons.CLOSE);
		close.setRole(Button.Role.PRIMARY);
		close.onClick(this::close);

		try {

			content.add(close, 2, details.size() * 2 + 2);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

	}

	private static View buildContent ( String title, LinkedHashMap<String, String> details ) {

		int[] Y = new int[details.size() * 2 + 2];
		Arrays.fill(Y, 1);
		Y[0] = 2;
		Y[Y.length - 1] = 2;

		View content = new View(null, new int[]{ 1, 2, 1 }, Y);

		content.setPadding(3, 1);

		try {

			content.add(new Label(content, title, TextRole.HEADING), 1, 1, 3, 1);

			int row = 2;

			for ( Map.Entry<String, String> detail : details.entrySet() ) {

				content.add(new Label(content, detail.getKey(), TextRole.LABEL), 1, row++, 3, 1);
				content.add(new Label(content, detail.getValue(), TextRole.HEADING), 1, row++, 3, 1);

			}

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		return content;

	}

}
