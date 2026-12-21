package com.termux.app.sly;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.termux.R;

import java.util.ArrayList;
import java.util.List;

public class SlyMessageAdapter extends RecyclerView.Adapter<SlyMessageAdapter.VH> {
    public static class Msg {
        public final String role;
        public final String text;
        public Msg(String role, String text) { this.role = role; this.text = text; }
    }

    private final List<Msg> items = new ArrayList<>();

    public void add(Msg m) { items.add(m); notifyItemInserted(items.size() - 1); }
    public void clear() { items.clear(); notifyDataSetChanged(); }
    public List<Msg> getItems() { return items; }

    @Override public int getItemViewType(int position) {
        return "user".equals(items.get(position).role) ? 1 : 2;
    }

    @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout = viewType == 1 ? R.layout.item_sly_message_user : R.layout.item_sly_message_ai;
        View v = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
        return new VH(v);
    }

    @Override public void onBindViewHolder(@NonNull VH holder, int position) {
        holder.text.setText(items.get(position).text);
    }

    @Override public int getItemCount() { return items.size(); }

    static class VH extends RecyclerView.ViewHolder {
        TextView text;
        VH(@NonNull View itemView) { super(itemView); text = itemView.findViewById(R.id.sly_msg_text); }
    }
}
