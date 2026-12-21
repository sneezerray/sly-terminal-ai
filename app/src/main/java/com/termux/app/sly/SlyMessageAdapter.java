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
        public String text;
        public Msg(String role, String text) { this.role = role; this.text = text; }
    }

    public interface CopyListener { void onCopy(String text); }

    private final List<Msg> items = new ArrayList<>();
    private CopyListener copyListener;

    public void setCopyListener(CopyListener l) { copyListener = l; }
    public void add(Msg m) { items.add(m); notifyItemInserted(items.size() - 1); }
    public void clear() { items.clear(); notifyDataSetChanged(); }
    public List<Msg> getItems() { return items; }
    public int size() { return items.size(); }

    public void replaceLast(String role, String text) {
        if (items.isEmpty()) { add(new Msg(role, text)); return; }
        int i = items.size() - 1;
        items.set(i, new Msg(role, text));
        notifyItemChanged(i);
    }

    public void updateAt(int position, String text) {
        if (position < 0 || position >= items.size()) return;
        items.get(position).text = text;
        notifyItemChanged(position);
    }

    @Override public int getItemViewType(int position) {
        return "user".equals(items.get(position).role) ? 1 : 2;
    }

    @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layout = viewType == 1 ? R.layout.item_sly_message_user : R.layout.item_sly_message_ai;
        View v = LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
        return new VH(v);
    }

    @Override public void onBindViewHolder(@NonNull VH holder, int position) {
        final Msg msg = items.get(position);
        holder.text.setText(msg.text);
        holder.itemView.setOnLongClickListener(v -> {
            if (copyListener != null && !"typing".equals(msg.role)) {
                copyListener.onCopy(msg.text);
                return true;
            }
            return false;
        });
    }

    @Override public int getItemCount() { return items.size(); }

    static class VH extends RecyclerView.ViewHolder {
        final TextView text;
        VH(@NonNull View itemView) {
            super(itemView);
            text = itemView.findViewById(R.id.sly_msg_text);
        }
    }
}
