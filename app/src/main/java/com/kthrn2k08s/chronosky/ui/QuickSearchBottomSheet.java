package com.kthrn2k08s.chronosky.ui;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.textfield.TextInputEditText;
import com.kthrn2k08s.chronosky.R;
import com.kthrn2k08s.chronosky.domain.CelestialBody;
import com.kthrn2k08s.chronosky.domain.Dso;
import com.kthrn2k08s.chronosky.domain.Star;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Material 3 Quick Search sheet allowing instant filtering and Target Finder Arrow
 * lock-on for any star, constellation, or satellite in the local JSON catalog.
 */
public class QuickSearchBottomSheet extends BottomSheetDialogFragment {

    public interface OnTargetSelectedListener {
        void onTargetSelected(@NonNull CelestialBody body);
    }

    private List<CelestialBody> catalog = Collections.emptyList();
    private final List<CelestialBody> filtered = new ArrayList<>();
    private OnTargetSelectedListener listener;
    private ArrayAdapter<CelestialBody> adapter;

    public void setCatalog(@NonNull List<CelestialBody> catalog) {
        this.catalog = catalog;
    }

    public void setOnTargetSelectedListener(@Nullable OnTargetSelectedListener listener) {
        this.listener = listener;
    }

    @Override
    public int getTheme() {
        return R.style.ThemeOverlay_ChronoSkyAR_BottomSheet;
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.bottom_sheet_quick_search, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        TextInputEditText etSearch = view.findViewById(R.id.etQuickSearch);
        ListView lvResults = view.findViewById(R.id.lvSearchResults);

        filterCatalog("");

        adapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_2, android.R.id.text1, filtered) {
            @NonNull
            @Override
            public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                View row = super.getView(position, convertView, parent);
                CelestialBody body = filtered.get(position);
                TextView t1 = row.findViewById(android.R.id.text1);
                TextView t2 = row.findViewById(android.R.id.text2);
                t1.setText(body.getName());
                t1.setTextColor(requireContext().getColor(R.color.starlight_white));
                String status = body.isVisibleAboveHorizon()
                        ? String.format(Locale.US, "%s • AZ %.0f° EL %.0f°", body.getBodyType().name(), body.getAzimuthDeg(), body.getElevationDeg())
                        : String.format(Locale.US, "%s • Below Horizon", body.getBodyType().name());
                t2.setText(status);
                t2.setTextColor(requireContext().getColor(R.color.sky_cyan));
                return row;
            }
        };
        lvResults.setAdapter(adapter);

        lvResults.setOnItemClickListener((parent, itemView, position, id) -> {
            CelestialBody selected = filtered.get(position);
            if (listener != null) {
                listener.onTargetSelected(selected);
            }
            dismiss();
        });

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                filterCatalog(s != null ? s.toString() : "");
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
    }

    private void filterCatalog(String query) {
        String q = query.trim().toLowerCase(Locale.US);
        filtered.clear();
        int maxResults = 100;
        for (CelestialBody body : catalog) {
            if (filtered.size() >= maxResults) {
                break;
            }
            if (q.isEmpty()) {
                // On empty query, show Sun, Moon, Planets, Satellites, Constellations, Messier highlights, and named Stars
                if (body instanceof Star && !((Star) body).hasProperName()) {
                    continue;
                }
                if (body instanceof Dso && body.getMagnitude() > 4.5) {
                    continue;
                }
                filtered.add(body);
            } else if (body.getName().toLowerCase(Locale.US).contains(q)
                    || body.getBodyType().name().toLowerCase(Locale.US).contains(q)) {
                filtered.add(body);
            }
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }
}
