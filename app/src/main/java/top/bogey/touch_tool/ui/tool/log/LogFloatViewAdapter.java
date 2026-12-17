package top.bogey.touch_tool.ui.tool.log;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.Point;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;

import com.google.android.material.card.MaterialCardView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.DateTimeLog;
import top.bogey.touch_tool.bean.other.log.Log;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.NormalLog;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.save.log.LogSave;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.databinding.FloatLogActionItemBinding;
import top.bogey.touch_tool.databinding.FloatLogActionValueItemBinding;
import top.bogey.touch_tool.databinding.FloatLogDateTimeItemBinding;
import top.bogey.touch_tool.databinding.FloatLogNormalItemBinding;
import top.bogey.touch_tool.ui.InstantActivity;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.BlueprintView;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.tree.TreeAdapter;
import top.bogey.touch_tool.utils.tree.TreeNode;

public class LogFloatViewAdapter extends TreeAdapter {
    // 只在主线程绑定时间，保留毫秒精度。
    private final SimpleDateFormat timestamp = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault());
    private Task task;
    private TreeNode selected;

    @NonNull
    @Override
    public TreeAdapter.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return switch (viewType) {
            case 1 -> new ViewHolder(FloatLogActionItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
            case 2 -> new ViewHolder(FloatLogDateTimeItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
            default -> new ViewHolder(FloatLogNormalItemBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        };
    }

    @Override
    public int getItemViewType(int position) {
        TreeNode treeNode = treeNodes.get(position);
        LogInfo logInfo = (LogInfo) treeNode.getData();
        if (logInfo == null) return 0;
        if (logInfo.getLogObject() instanceof ActionLog) return 1;
        if (logInfo.getLogObject() instanceof DateTimeLog) return 2;
        return 0;
    }

    private LogSave save;
    private long generation;
    private int roots;
    private final Map<String, LogNode> nodes = new HashMap<>();
    private final Set<String> watching = new LinkedHashSet<>();

    // 只在切换任务或清空日志时重置树和搜索位置。
    public void setLogSave(LogSave logSave) {
        save = logSave;
        task = TaskSaver.getInstance().getTask(save.getKey());
        generation = save.getGeneration();
        roots = 0;
        selected = null;
        nodes.clear();
        watching.clear();
        setTreeNodes(new ArrayList<>());
        refreshLogs();
    }

    // 历史记录延迟加载，每批只处理新增的根和前后两次执行路径。
    public void refreshLogs() {
        if (save == null) return;
        if (generation != save.getGeneration()) {
            setLogSave(save);
            return;
        }
        int first = treeNodes.size();
        int count = save.getLogCount();
        while (roots < count) treeNodes.add(new LogNode(String.valueOf(++roots)));
        if (first < treeNodes.size()) notifyItemRangeInserted(first, treeNodes.size() - first);

        Map<String, Boolean> live = save.livePath();
        Set<String> changed = new LinkedHashSet<>(watching);
        watching.clear();
        changed.addAll(live.keySet());
        for (String uid : changed) {
            LogNode node = nodes.get(uid);
            if (node != null) node.refresh(Boolean.TRUE.equals(live.get(uid)));
        }
        watching.addAll(live.keySet());
    }

    // 同一编号始终复用同一行，用户手动收起后不再自动展开。
    private class LogNode extends TreeNode {
        private final String uid;
        private boolean running;
        private boolean opened;

        LogNode(String uid) {
            this.uid = uid;
            nodes.put(uid, this);
        }

        @Override
        public LogInfo getData() {
            if (nodeData == null) {
                if (save.isRunning(uid)) {
                    running = true;
                    watching.add(uid);
                }
                nodeData = save.getLog(uid);
                if (nodeData instanceof LogInfo info) appendChildren(info.childrenFrom(children.size()));
            }
            return (LogInfo) nodeData;
        }

        @Override
        public List<TreeNode> getChildren() {
            getData();
            return children;
        }

        @Override
        public void setDepth(int depth) {
            this.depth = depth;
        }

        // 子列表只追加，保留已有子树和各层展开状态。
        private void appendChildren(List<String> ids) {
            for (String id : ids) addChild(new LogNode(id));
        }

        private void refresh(boolean executing) {
            int previous = children.size();
            boolean rebind = running != executing;
            running = executing;
            if (nodeData == null || (!executing && rebind)) {
                nodeData = null;
                getData();
                rebind = true;
            } else if (executing) {
                List<String> delta = save.runningChildren(uid, previous);
                if (delta != null) appendChildren(delta);
            }
            if (!rebind && previous == children.size() && (opened || children.isEmpty())) return;
            int index = treeNodes.lastIndexOf(this);
            if (index < 0) return;
            if (!opened && !children.isEmpty() && !expanded) {
                expandNode(this);
                return;
            }
            if (rebind || previous == 0) notifyItemChanged(index);
            if (expanded && previous < children.size()) {
                // 从原来最后一个子节点开始，越过它已展开的后代。
                int insert = previous == 0 ? index + 1 : treeNodes.lastIndexOf(children.get(previous - 1)) + 1;
                while (insert < treeNodes.size() && treeNodes.get(insert).getDepth() > depth) insert++;
                treeNodes.addAll(insert, children.subList(previous, children.size()));
                notifyItemRangeInserted(insert, children.size() - previous);
            }
        }

        @Override
        public void setExpanded(boolean expanded) {
            opened = true;
            super.setExpanded(expanded);
        }
    }

    // 按节点跟踪高亮，在它前面插入新分支也不会错选。
    boolean hasSelection() {
        return selected != null;
    }

    void clearSelection() {
        if (selected == null) return;
        int index = treeNodes.lastIndexOf(selected);
        selected = null;
        if (index >= 0) notifyItemChanged(index);
    }

    @Override
    public void collapseNode(TreeNode node) {
        super.collapseNode(node);
        if (selected != null && !treeNodes.contains(selected)) selected = null;
    }

    // 只从根遍历，避免已展开的子行在导出时重复。
    public List<LogInfo> getLogs() {
        List<LogInfo> logs = new ArrayList<>();
        for (TreeNode node : treeNodes) {
            if (node.getParent() == null) collectLogs(node, logs);
        }
        return logs;
    }

    private void collectLogs(TreeNode node, List<LogInfo> logs) {
        LogInfo info = (LogInfo) node.getData();
        if (info == null) return;
        logs.add(info);
        for (TreeNode child : node.getChildren()) collectLogs(child, logs);
    }

    public int searchLog(String text, boolean isNext) {
        int index = selected == null ? -1 : treeNodes.indexOf(selected);
        clearSelection();
        if (text.isEmpty()) return -1;
        List<TreeNode> range = treeNodes;
        if (index >= 0) range = isNext ? treeNodes.subList(index + 1, treeNodes.size()) : treeNodes.subList(0, index);
        selected = findTreeNode(range, text, isNext);
        if (selected == null) return -1;
        expandNode(selected);
        return treeNodes.indexOf(selected);
    }

    private TreeNode findTreeNode(List<TreeNode> treeNodes, String text, boolean isNext) {
        boolean pinyinMatch = SettingSaver.BLUEPRINT_SEARCH_WITH_PINYIN.get();
        boolean posMatch = SettingSaver.BLUEPRINT_SEARCH_WITH_POSITION.get();
        boolean caseMatch = SettingSaver.BLUEPRINT_SEARCH_WITH_CASE.get();
        boolean regexMatch = SettingSaver.BLUEPRINT_SEARCH_WITH_REGEX.get();

        if (!caseMatch) text = text.toLowerCase();
        Pattern pattern = null;
        if (regexMatch) pattern = AppUtil.getPattern(text);

        if (isNext) {
            for (int i = 0; i < treeNodes.size(); i++) {
                TreeNode treeNode = treeNodes.get(i);

                LogInfo logInfo = (LogInfo) treeNode.getData();
                if (logInfo == null) continue;
                String logString = logInfo.getLog();
                if (!caseMatch) logString = logString.toLowerCase();
                if (pattern == null) {
                    if (logString.contains(text)) return treeNode;
                } else {
                    if (pattern.matcher(logString).find()) return treeNode;
                }
                if (pinyinMatch) {
                    if (AppUtil.isPinyinContains(logString, text)) return treeNode;
                }

                Log log = logInfo.getLogObject();
                if (log instanceof ActionLog actionLog) {
                    Task actionTask = TaskSaver.getInstance().downFindTask(task, actionLog.getTaskId());
                    if (actionTask == null) continue;
                    Action action = actionTask.getAction(actionLog.getActionId());
                    if (action == null) continue;

                    if (posMatch) {
                        Point pos = action.getPos();
                        String posString = pos.x + "," + pos.y;
                        if (pattern == null) {
                            if (posString.contains(text)) return treeNode;
                        } else {
                            if (pattern.matcher(posString).find()) return treeNode;
                        }
                    }

                    String fullDescription = action.getFullDescription();
                    if (!caseMatch) fullDescription = fullDescription.toLowerCase();
                    if (pattern == null) {
                        if (fullDescription.contains(text)) return treeNode;
                    } else {
                        if (pattern.matcher(fullDescription).find()) return treeNode;
                    }
                }

                if (!treeNode.isExpanded()) {
                    TreeNode tree = findTreeNode(treeNode.getChildren(), text, true);
                    if (tree != null) return tree;
                }
            }
        } else {
            for (int i = treeNodes.size() - 1; i >= 0; i--) {
                TreeNode treeNode = treeNodes.get(i);

                if (!treeNode.isExpanded()) {
                    TreeNode tree = findTreeNode(treeNode.getChildren(), text, false);
                    if (tree != null) return tree;
                }

                LogInfo logInfo = (LogInfo) treeNode.getData();
                if (logInfo == null) continue;
                String logString = logInfo.getLog();
                if (!caseMatch) logString = logString.toLowerCase();
                if (pattern == null) {
                    if (logString.contains(text)) return treeNode;
                } else {
                    if (pattern.matcher(logString).find()) return treeNode;
                }
                if (pinyinMatch) {
                    if (AppUtil.isPinyinContains(logString, text)) return treeNode;
                }

                Log log = logInfo.getLogObject();
                if (log instanceof ActionLog actionLog) {
                    Task actionTask = TaskSaver.getInstance().downFindTask(task, actionLog.getTaskId());
                    if (actionTask == null) continue;
                    Action action = actionTask.getAction(actionLog.getActionId());
                    if (action == null) continue;

                    if (posMatch) {
                        Point pos = action.getPos();
                        String posString = pos.x + "," + pos.y;
                        if (pattern == null) {
                            if (posString.contains(text)) return treeNode;
                        } else {
                            if (pattern.matcher(posString).find()) return treeNode;
                        }
                    }

                    String fullDescription = action.getFullDescription();
                    if (!caseMatch) fullDescription = fullDescription.toLowerCase();
                    if (pattern == null) {
                        if (fullDescription.contains(text)) return treeNode;
                    } else {
                        if (pattern.matcher(fullDescription).find()) return treeNode;
                    }
                }
            }
        }

        return null;
    }

    public class ViewHolder extends TreeAdapter.ViewHolder {
        private final Context context;
        private FloatLogNormalItemBinding normalBinding;
        private FloatLogActionItemBinding actionBinding;
        private FloatLogDateTimeItemBinding dateTimeBinding;

        public ViewHolder(@NonNull FloatLogNormalItemBinding binding) {
            super(LogFloatViewAdapter.this, binding.getRoot());
            context = binding.getRoot().getContext();
            this.normalBinding = binding;

            binding.copyButton.setOnClickListener(v -> {
                LogInfo logInfo = (LogInfo) node.getData();
                if (logInfo == null) return;
                AppUtil.copyToClipboard(context, logInfo.getLog());
            });
        }

        public ViewHolder(@NonNull FloatLogActionItemBinding binding) {
            super(LogFloatViewAdapter.this, binding.getRoot());
            context = binding.getRoot().getContext();
            this.actionBinding = binding;

            binding.gotoButton.setOnClickListener(v -> {
                if (node == null) return;
                LogInfo logInfo = (LogInfo) node.getData();
                if (logInfo == null) return;
                Log log = logInfo.getLogObject();
                if (log instanceof ActionLog actionLog) {
                    Task topTask = TaskSaver.getInstance().getTask(actionLog.getTopTaskId());
                    if (topTask != null) {
                        Task currTask = topTask.downFindTask(actionLog.getTaskId());
                        if (currTask != null) {
                            Action action = currTask.getAction(actionLog.getActionId());
                            if (action != null) {
                                if (!BlueprintView.tryFocusAction(currTask, action)) {
                                    Intent intent = new Intent(context, MainActivity.class);
                                    intent.setAction(MainActivity.INTENT_KEY_OPEN_TASK);
                                    intent.putExtra(InstantActivity.TASK_ID, task.getId());
                                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                    context.startActivity(intent);
                                }
                            }
                        }
                    }
                    clearSelection();
                    selected = node;
                    int index = getBindingAdapterPosition();
                    if (index >= 0) notifyItemChanged(index);
                }
            });

            binding.expandButton.setOnClickListener(v -> switchNodeExpand(node));
        }

        public ViewHolder(@NonNull FloatLogDateTimeItemBinding binding) {
            super(LogFloatViewAdapter.this, binding.getRoot());
            context = binding.getRoot().getContext();
            this.dateTimeBinding = binding;
        }

        @Override
        public void onClicked(View view) {
            super.onClicked(view);
            clearSelection();
        }

        @SuppressLint("SetTextI18n")
        public void refresh(TreeNode node) {
            super.refresh(node);

            LogInfo logInfo = (LogInfo) node.getData();
            if (logInfo == null) {
                String error = context.getString(R.string.task_running_log_load_error);

                if (normalBinding != null) {
                    normalBinding.title.setText(error);
                    normalBinding.time.setText("");
                }
                if (actionBinding != null) {
                    actionBinding.title.setText(error);
                    actionBinding.time.setText("");
                }
                if (dateTimeBinding != null) {
                    dateTimeBinding.title.setText("");
                }
                return;
            }

            Log log = logInfo.getLogObject();
            this.node = node;

            if (log instanceof NormalLog normalLog && normalBinding != null) {
                normalBinding.title.setText(normalLog.getLog());
                normalBinding.time.setText(logInfo.getTime(context));
            }

            if (log instanceof ActionLog actionLog && actionBinding != null) {
                Action action = null;
                Task topTask = TaskSaver.getInstance().getTask(actionLog.getTopTaskId());
                if (topTask != null) {
                    Task currTask = topTask.downFindTask(actionLog.getTaskId());
                    if (currTask != null) {
                        action = currTask.getAction(actionLog.getActionId());
                    }
                }
                actionBinding.gotoButton.setVisibility(action != null ? View.VISIBLE : View.GONE);
                int size = node.getChildren().size();
                actionBinding.expandButton.setVisibility(size > 0 ? View.VISIBLE : View.INVISIBLE);
                actionBinding.expandButton.setIconResource(node.isExpanded() ? R.drawable.icon_keyboard_arrow_down : R.drawable.icon_keyboard_arrow_right);
                actionBinding.expandButton.setContentDescription(actionBinding.expandButton.getContext().getString(node.isExpanded() ? R.string.control_log_fold : R.string.control_log_branch));
                boolean executing = ((LogNode) node).running;
                actionBinding.title.setTextColor(DisplayUtil.getAttrColor(context, executing
                        ? androidx.appcompat.R.attr.colorPrimary : com.google.android.material.R.attr.colorOnSurface));
                actionBinding.title.setText(executing
                        ? context.getString(R.string.log_executing, actionLog.getLog()) : actionLog.getLog());
                String time = timestamp.format(logInfo.getTime());
                actionBinding.time.setText(time);
                actionBinding.icon.setImageResource(actionLog.isExecute() ? R.drawable.icon_shuffle : R.drawable.icon_equal);

                actionBinding.valueBox.removeAllViews();
                if (action != null) {
                    Point pos = action.getPos();
                    actionBinding.time.setText(time + "  ·  " + pos.x + "," + pos.y);
                    if (selected == node) bindValues(actionLog, action);
                }
                actionBinding.valueCard.setVisibility(actionBinding.valueBox.getChildCount() > 0 ? View.VISIBLE : View.GONE);
            }

            if (log instanceof DateTimeLog dateTimeLog && dateTimeBinding != null) {
                dateTimeBinding.title.setText(dateTimeLog.getLog());
            }

            if (itemView instanceof MaterialCardView cardView) {
                if (selected == node) {
                    cardView.setCardBackgroundColor(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorTertiaryContainer));
                } else {
                    cardView.setCardBackgroundColor(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurfaceContainerHighest));
                }
            }
        }

        // 仅选中行创建针脚控件，避免高频刷新反复创建隐藏视图。
        private void bindValues(ActionLog actionLog, Action currentAction) {
            actionLog.getValues().forEach((key, value) -> {
                Pin pinById = currentAction.getPinById(key);
                if (pinById == null) return;
                FloatLogActionValueItemBinding itemBinding = FloatLogActionValueItemBinding.inflate(LayoutInflater.from(context), actionBinding.valueBox, true);
                itemBinding.title.setText(pinById.getTitle());
                if (value instanceof PinImage pinImage) {
                    itemBinding.image.setImageBitmap(pinImage.getImage());
                } else {
                    itemBinding.content.setText(value.toString());
                }
            });
        }
    }
}
