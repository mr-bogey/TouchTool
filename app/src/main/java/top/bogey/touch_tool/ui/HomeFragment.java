package top.bogey.touch_tool.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

// 导航图的起始占位页：底部三个 Tab 页由 MainActivity 常驻持有，不进导航返回栈，
// 这里只占住起始目的地，让二级页（蓝图、虚拟屏、模型管理）能正常压栈与弹栈
public class HomeFragment extends Fragment {
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return null;
    }
}
