package bg.znestorov.sofbus24.automation;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;

import java.util.List;

import bg.znestorov.sofbus24.entity.VehicleEntity;
import bg.znestorov.sofbus24.main.R;

/**
 * Shows the stops in the settings of the arrivals widget. The found stops are in groups with the
 * same name and the favourite ones are in a single group.
 */
class ArrivalsWidgetStopAdapter extends ArrayAdapter<ArrivalsWidgetStop> {

    private static final int GROUP_RADIUS = 20;
    private static final int ROW_RADIUS = 4;

    private final boolean areFavourites;

    ArrivalsWidgetStopAdapter(Context context, List<ArrivalsWidgetStop> stops, boolean areFavourites) {
        super(context, 0, stops);
        this.areFavourites = areFavourites;
    }

    @Override
    public View getView(int position, View convertView, final ViewGroup parent) {
        View view = convertView != null ? convertView : LayoutInflater.from(getContext())
                .inflate(R.layout.activity_arrivals_widget_stop, parent, false);
        ArrivalsWidgetStop stop = getItem(position);
        boolean isFirst = !isSameGroup(position, position - 1);
        boolean isLast = !isSameGroup(position, position + 1);

        TextView headerView = (TextView) view.findViewById(R.id.arrivals_widget_setup_header);
        headerView.setVisibility(isFirst ? View.VISIBLE : View.GONE);
        headerView.setText(areFavourites
                ? getContext().getString(R.string.edit_tabs_favourites) : stop.name);

        view.findViewById(R.id.arrivals_widget_setup_row).setBackground(
                ArrivalsWidgetActivity.createBackground(getContext(), R.color.arrivals_widget_tile, 0,
                        isFirst ? GROUP_RADIUS : ROW_RADIUS, isLast ? GROUP_RADIUS : ROW_RADIUS));

        // The numbers of the metro stations are not shown at the stations
        ((TextView) view.findViewById(R.id.arrivals_widget_setup_number)).setText(stop.isMetro
                ? getContext().getString(R.string.sch_search_tab_metro) : stop.number);
        setText(view, R.id.arrivals_widget_setup_name, areFavourites ? stop.name : "");
        setText(view, R.id.arrivals_widget_setup_direction, stop.direction.isEmpty() ? ""
                : getContext().getString(R.string.arrivals_widget_to, stop.direction));
        setText(view, R.id.arrivals_widget_setup_lines, createLinesText(stop.lines));

        return view;
    }

    private boolean isSameGroup(int position, int otherPosition) {
        return otherPosition >= 0 && otherPosition < getCount() && (areFavourites
                || getItem(position).name.equalsIgnoreCase(getItem(otherPosition).name));
    }

    private static void setText(View view, int textId, CharSequence text) {
        TextView textView = (TextView) view.findViewById(textId);
        textView.setText(text);
        textView.setVisibility(text.length() == 0 ? View.GONE : View.VISIBLE);
    }

    /**
     * Create a text with the numbers of all lines and an icon before each type
     */
    private CharSequence createLinesText(List<VehicleEntity> lines) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        int size = Math.round(12 * getContext().getResources().getDisplayMetrics().density);
        String previousType = null;
        for (VehicleEntity line : lines) {
            String type = ApiInput.getVehicleType(line.getType());
            int color = getContext().getColor(ArrivalsWidgetRenderer.getColorId(type, line.getNumber()));
            int iconId = ArrivalsWidgetRenderer.getIconId(type);

            text.append(text.length() == 0 ? "" : "  ");
            if (iconId != 0 && !type.equals(previousType)) {
                Drawable icon = getContext().getDrawable(iconId).mutate();
                icon.setTint(color);
                icon.setBounds(0, 0, size, size);
                text.append("\u00A0\u00A0");
                text.setSpan(new ImageSpan(icon, ImageSpan.ALIGN_BASELINE),
                        text.length() - 2, text.length() - 1, 0);
            }
            text.append(line.getNumber());
            text.setSpan(new ForegroundColorSpan(color),
                    text.length() - line.getNumber().length(), text.length(), 0);
            previousType = type;
        }

        return text;
    }

}
