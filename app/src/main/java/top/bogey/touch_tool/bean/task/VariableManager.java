package top.bogey.touch_tool.bean.task;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.HashMap;

import top.bogey.touch_tool.service.RuntimeBindings;

public class VariableManager implements IVariableManager {
    private transient Task parent;
    private final List<Variable> vars = new ArrayList<>();
    private transient volatile HashMap<String, Variable> byId;

    public VariableManager(Task parent) {
        this.parent = parent;
    }

    public void setParent(Task parent) {
        byId = null;
        this.parent = parent;
        for (Variable var : vars) {
            var.setParent(parent);
        }
    }

    public void setNewParent(Task parent) {
        byId = null;
        this.parent = parent;
        List<Variable> list = new ArrayList<>(vars);
        vars.clear();
        for (Variable variable : list) {
            Variable copy = variable.copy();
            copy.setParent(parent);
            vars.add(copy);
        }
    }

    @Override
    public boolean addVariable(Variable variable) {
        Variable var = findLocal(variable.getId());
        if (var != null) return false;
        vars.add(variable);
        byId = null;
        variable.setParent(parent);
        return true;
    }

    @Override
    public void removeVariable(String id) {
        Variable var = getVariable(id);
        if (var == null) return;
        vars.remove(var);
        byId = null;
    }

    @Override
    public Variable getVariable(String id) {
        if (!RuntimeBindings.JAVA_RUNTIME_INDEX || vars.size() < 16) return findLocal(id);
        HashMap<String, Variable> local = byId;
        if (local == null) {
            local = new HashMap<>();
            for (Variable var : vars) local.putIfAbsent(var.getId(), var);
            byId = local;
        }
        return local.get(id);
    }

    // 索引仅限本层。父作用域仍逐层查找，全局变量保留 VariableSaver 的实时查询。
    private Variable findLocal(String id) {
        for (int i = 0; i < vars.size(); i++) {
            Variable var = vars.get(i);
            if (Objects.equals(var.getId(), id)) {
                return var;
            }
        }
        return null;
    }

    @Override
    public List<Variable> getVariables() {
        return vars;
    }

    @Override
    public Variable upFindVariable(String id) {
        Variable var = getVariable(id);
        if (var != null) return var;
        Task task = parent.getParent();
        if (task != null) return task.upFindVariable(id);
        return null;
    }

    @Override
    public Variable downFindVariable(String id) {
        Variable var = getVariable(id);
        if (var != null) return var;
        for (Task task : parent.getTasks()) {
            var = task.downFindVariable(id);
            if (var != null) return var;
        }
        return null;
    }

    @Override
    public Variable findVariableByName(String name) {
        for (Variable var : vars) {
            if (Objects.equals(var.getTitle(), name)) {
                return var;
            }
        }
        return null;
    }
}
