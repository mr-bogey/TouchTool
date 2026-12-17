package top.bogey.touch_tool.ui.tool.model_manager;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.model.LiteRTModel;
import top.bogey.touch_tool.bean.save.model.ModelSaver;
import top.bogey.touch_tool.bean.save.model.OcrModel;
import top.bogey.touch_tool.bean.save.model.OcrModelConfig;
import top.bogey.touch_tool.bean.save.model.YoloModel;
import top.bogey.touch_tool.databinding.ViewToolModelManagerItemBinding;
import top.bogey.touch_tool.utils.AppUtil;

public class ModelManagerAdapter extends RecyclerView.Adapter<ModelManagerAdapter.ViewHolder> {
    private final List<LiteRTModel> models = new ArrayList<>();

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(ViewToolModelManagerItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.refresh(models.get(position));
    }

    @Override
    public int getItemCount() {
        return models.size();
    }

    public void refresh() {
        models.clear();
        models.addAll(ModelSaver.getInstance().getModelList());
        notifyDataSetChanged();
    }

    public class ViewHolder extends RecyclerView.ViewHolder {
        private final ModelSaver modelSaver = ModelSaver.getInstance();
        private final Context context;
        private final ViewToolModelManagerItemBinding binding;
        private final Handler handler;
        private boolean delete;
        private final Runnable resetDelete = this::resetDelete;

        // 当前模型改变或确认超时后恢复按钮状态。
        private void resetDelete() {
            if (!delete) return;
            handler.removeCallbacks(resetDelete);
            delete = false;
            binding.delete.setChecked(false);
            binding.delete.setContentDescription(context.getString(R.string.control_model_delete));
        }

        private LiteRTModel model;

        public ViewHolder(ViewToolModelManagerItemBinding binding) {
            super(binding.getRoot());
            this.context = binding.getRoot().getContext();
            this.binding = binding;
            this.handler = new Handler(Looper.getMainLooper());

            binding.delete.setOnClickListener(v -> {
                if (delete) {
                    modelSaver.removeModel(context, model.getId());
                    int index = getBindingAdapterPosition();
                    models.remove(index);
                    notifyItemRemoved(index);
                } else {
                    delete = true;
                    binding.delete.setChecked(true);
                    binding.delete.setContentDescription(context.getString(R.string.control_confirm_delete));
                    handler.postDelayed(resetDelete, 2000);
                }
            });

            binding.getRoot().setOnClickListener(v -> {
                if (model instanceof YoloModel yoloModel) {
                    List<String> labels = yoloModel.getLabels();
                    String[] labelsArray = new String[labels.size()];
                    labels.toArray(labelsArray);

                    new MaterialAlertDialogBuilder(context)
                            .setItems(labelsArray, (dialog, which) -> AppUtil.copyToClipboard(context, labels.get(which)))
                            .setTitle(R.string.model_manager_model_labels)
                            .show();
                } else if (model instanceof OcrModel ocrModel && ocrModel.getDetConfig() != null) {
                    // OCR 模型的检测参数：阈值、框置信度、外扩比例
                    OcrModelConfig config = ocrModel.getDetConfig();
                    OcrParamsDialog dialog = new OcrParamsDialog(context, config);
                    new MaterialAlertDialogBuilder(context)
                            .setTitle(R.string.ocr_params_title)
                            .setView(dialog)
                            .setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.enter, (d, which) -> {
                                if (dialog.applyTo(config)) {
                                    modelSaver.saveModel(ocrModel);
                                    Toast.makeText(context, R.string.ocr_params_saved, Toast.LENGTH_SHORT).show();
                                }
                            })
                            .show();
                }
            });
        }

        public void refresh(LiteRTModel modelInfo) {
            if (model != modelInfo) resetDelete();
            this.model = modelInfo;

            binding.name.setText(modelInfo.getName());
            binding.desc.setText(modelInfo.getDescription());
            binding.time.setText(modelInfo.getType().toString() + "-" + AppUtil.formatDate(context, modelInfo.getTime(), true));
            binding.version.setText(modelInfo.getAuthor());
        }
    }
}
