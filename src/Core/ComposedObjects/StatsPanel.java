package Core.ComposedObjects;

import Core.Swing.Label;
import Core.Swing.UIComponent;
import Core.Swing.View;
import Core.Utilities.AppError;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;

/** A rounded card showing a column of name/value pairs, e.g. "Hours" over "19". */
public class StatsPanel extends View {
	
	private final Label[] names;
	private final Label[] values;
	
	public StatsPanel ( UIComponent<?> parent, String... statNames ) {
		
		super(parent, new int[]{ 1 }, rows(statNames.length));
		setPadding(4, 0);
		setCornerRadius(48);
		setFill(Theme::cardBackground);
		
		names = new Label[statNames.length];
		values = new Label[statNames.length];
		
		for ( int i = 0; i < statNames.length; i++ ) {
			
			names[i] = new Label(this, statNames[i], TextRole.LABEL);
			values[i] = new Label(this, "", TextRole.HEADING);
			names[i].setColor(() -> Theme.readableOn(Theme.cardBackground()));
			values[i].setColor(() -> Theme.readableOn(Theme.cardBackground()));
			
			try {
				add(names[i], 1, i * 3 + 2);
				add(values[i], 1, i * 3 + 3);
			} catch ( AppWarning e ) {
				AppError.log(e);
			}
			
		}
		
	}
	
	/** Rows per stat: a spacer, the name, the value; plus a spacer at the end. */
	private static int[] rows ( int stats ) {
		
		int[] rows = new int[stats * 3 + 1];
		java.util.Arrays.fill(rows, 1);
		return rows;
		
	}
	
	public void setValue ( int index, String value ) {
		
		values[index].setText(value);
		
	}
	
	public String getValue ( int index ) {
		
		return values[index].getText();
		
	}
	
}
