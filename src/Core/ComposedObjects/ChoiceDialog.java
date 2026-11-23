package Core.ComposedObjects;

import Core.Utilities.AppError;

import Core.Swing.*;
import Core.Swing.Button;
import Core.Swing.Checkbox;
import Core.Swing.Dialog;
import Core.Swing.Label;
import Core.Swing.TextField;
import Core.Utilities.AppWarning;
import Core.Utilities.Theme.ButtonStyle;
import Core.Utilities.Theme.TextRole;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

public class ChoiceDialog extends Dialog {

	private static final int ROW_HEIGHT = 70;
	private static final int ROW_GAP = 15;

	private final View content;

	private final ItemList list;

	private final Button saveButton;

	private final boolean multiple;

	private final Function<String, String[]> options;

	private final Function<String, String> display;

	private final Set<String> selected = new LinkedHashSet<>();

	private String query = "";

	private ChoiceDialog ( Window owner, String title, boolean multiple, boolean searchable,
	                       Function<String, String[]> options, Function<String, String> display,
	                       Collection<String> initiallySelected ) {

		View newContent = new View(null, new int[]{ 1, 8, 1 }, searchable ? new int[]{ 2, 1, 2, 9, 2 } :
			   new int[]{ 2, 12, 2 });

		super(owner, title, newContent, DEFAULT_WIDTH, DEFAULT_HEIGHT);

		this.content = newContent;
		this.multiple = multiple;
		this.options = options;
		this.display = display;

		if ( initiallySelected != null ) selected.addAll(initiallySelected);

		list = new ItemList(content);
		list.setCard(true);
		list.setRowHeight(ROW_HEIGHT, ROW_GAP);

		View buttons = new View(content, new int[]{ 1, 1, 1 }, new int[]{ 1 });
		buttons.setPadding(0, 2);

		Button cancel = new Button(buttons, "Cancel", ButtonStyle.NAVIGATION);
		cancel.setIcon(Icons.CLOSE);
		cancel.setRole(Button.Role.CANCEL);
		cancel.onClick(this::close);

		saveButton = new Button(buttons, "Save", ButtonStyle.NAVIGATION);
		saveButton.setIcon(Icons.CHECK);
		saveButton.setRole(Button.Role.PRIMARY);

		try {

			content.add(new Label(content, title, TextRole.HEADING), 1, 1, 3, 1);

			int listRow = 2;

			if ( searchable ) {

				Label searchLabel = new Label(content, "Search by Name", TextRole.BODY);
				searchLabel.setAlignment(SwingConstants.LEFT);

				TextField search = new TextField(content);
				search.setAlignment(SwingConstants.LEFT);

				search.getComponent().getDocument().addDocumentListener(new DocumentListener() {
					@Override
					public void insertUpdate ( DocumentEvent e ) {

						applySearch(search.getText());

					}

					@Override
					public void removeUpdate ( DocumentEvent e ) {

						applySearch(search.getText());

					}

					@Override
					public void changedUpdate ( DocumentEvent e ) { }
				});

				content.add(searchLabel, 2, 2);
				content.add(search, 2, 3);

				listRow = 4;

			}

			content.add(list, 2, listRow);

			buttons.add(cancel, 1, 1);
			buttons.add(saveButton, 3, 1);

			content.add(buttons, 2, listRow + 1);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		rebuild();

	}

	public static ChoiceDialog multiple ( Window owner, String title, String[] options, String[] selected,
	                                      Consumer<String[]> onSave ) {

		ChoiceDialog dialog = new ChoiceDialog(owner, title, true, false, query -> options, item -> item,
			   Arrays.asList(selected));

		dialog.saveButton.onClick(() -> {

			onSave.accept(dialog.getSelectedInOrder(options));

			dialog.close();

		});

		return dialog;

	}

	public static ChoiceDialog single ( Window owner, String title, Function<String, String[]> search,
	                                    Function<String, String> display, Predicate<String> onSave ) {

		return single(new ChoiceDialog(owner, title, false, true, search, display, null), onSave);

	}

	public static ChoiceDialog single ( Window owner, String title, String[] options,
	                                    Function<String, String> display, Predicate<String> onSave ) {

		return single(new ChoiceDialog(owner, title, false, false, query -> options, display, null), onSave);

	}

	private static ChoiceDialog single ( ChoiceDialog dialog, Predicate<String> onSave ) {

		dialog.saveButton.onClick(() -> {

			String choice = dialog.selected.isEmpty() ? null : dialog.selected.iterator().next();

			if ( onSave.test(choice) ) dialog.close();

		});

		return dialog;

	}

	public View getContent () {

		return content;

	}

	public void showEmptyMessage ( String message ) {

		try {

			content.add(new Label(content, message, TextRole.HEADING), 2, 2);

		} catch ( AppWarning e ) {

			AppError.log(e);

		}

		saveButton.setVisible(false);

	}

	private String[] getSelectedInOrder ( String[] order ) {

		List<String> result = new ArrayList<>();

		for ( String option : order ) {

			if ( selected.contains(option) ) result.add(option);

		}

		return result.toArray(new String[0]);

	}

	private void applySearch ( String newQuery ) {

		query = newQuery;

		rebuild();

	}

	private void rebuild () {

		String[] items = options.apply(query);

		list.setRows(items.length, ( row, index ) -> {

			String item = items[index];

			if ( multiple ) {

				Checkbox checkbox = new Checkbox(row, display.apply(item));
				checkbox.getComponent().setHorizontalAlignment(SwingConstants.LEFT);
				checkbox.setSelected(selected.contains(item));

				checkbox.getComponent().addItemListener(e -> {

					if ( checkbox.isSelected() ) selected.add(item);
					else selected.remove(item);

				});

				return checkbox;

			}

			return ItemList.selectableButton(row, display.apply(item), selected.contains(item), () -> {

				selected.clear();
				selected.add(item);

				rebuild();

			});

		});

	}

}
