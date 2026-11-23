package SwingCards;

import Core.Utilities.AppError;

import Core.Swing.Label;
import Core.Swing.View;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme;
import Core.Utilities.Theme.TextRole;

public class LoadingView extends View {
	
	public LoadingView () {
		
		super(null, new int[]{ 1 }, new int[]{ 1, 1, 1 });
		
		this.setFill(Theme::background);
		
		try {
			
			this.add(new Label(this, "Loading\u2026", TextRole.TITLE), 1, 2);
			
		} catch ( AppWarning e ) {
			
			AppError.log(e);
			
		}
		
	}
	
}
