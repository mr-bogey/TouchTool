package top.bogey.touch_tool.ui.blueprint.card;

/**
 * 卡片拖动的「跟手」换算：把指针的屏幕位移折算成「整格位移 + 不足一格的视觉余量」。
 * <p>
 * 换算一律按屏幕像素算，一格在屏幕上是「内容网格 × 缩放」。拿未缩放的内容网格去折算，
 * 卡片就会以 scale 倍的速率跟手——默认缩放 0.75 时慢四分之一，表现为「卡片移动不跟手」：
 * 指尖已经走到卡片外面，卡片还落在后面，松手也补不回来。
 * <p>
 * 数据位置（{@code action.pos}）只写整格，余量只影响视觉，所以恒有：
 * 整格位移 × 屏幕格距 + 余量 = 指针自拖起点以来的位移。
 */
public final class CardDragMath {
    private CardDragMath() {
    }

    /**
     * 一格在屏幕上的像素数：内容网格（未乘缩放）× 缩放。
     */
    public static float screenStep(float contentGrid, float scale) {
        return contentGrid * scale;
    }

    /**
     * 拖动增量状态：记着「上一次落格时指针在哪」，每帧吃进当前指针位置，产出这次整体挪几格、
     * 剩多少余量。换算逻辑放这里而不是画布类里，单测才能跑同一份代码。
     */
    public static final class Tracker {
        private float lastX, lastY;
        private int dx, dy;
        private float restX, restY;

        /** 起拖或换基准：上一次落格位置对齐到当前指针，位移与余量清零（起步那段 slop 不补给卡片） */
        public void start(float x, float y) {
            lastX = x;
            lastY = y;
            dx = 0;
            dy = 0;
            restX = 0f;
            restY = 0f;
        }

        /**
         * 按当前指针位置换算一次。
         *
         * @param targetX     指针位置（与卡片位置同一坐标系：屏幕像素）
         * @param contentGrid 未缩放的内容网格
         * @param scale       当前缩放
         */
        public void update(float targetX, float targetY, float contentGrid, float scale) {
            float step = screenStep(contentGrid, scale);
            // 四舍五入而不是截断：指针走到半格就换格，松手时最多回拉半格
            if (step <= 0f) {
                dx = 0;
                dy = 0;
            } else {
                dx = Math.round((targetX - lastX) / step);
                dy = Math.round((targetY - lastY) / step);
            }
            lastX += dx * step;
            lastY += dy * step;
            restX = targetX - lastX;
            restY = targetY - lastY;
        }

        /** 这次要整体挪几格（数据坐标，未换算成像素） */
        public int getDx() {
            return dx;
        }

        public int getDy() {
            return dy;
        }

        /** 不足一格的视觉余量（屏幕像素）：卡片视觉位置 = 整格位置 + 余量 */
        public float getRestX() {
            return restX;
        }

        public float getRestY() {
            return restY;
        }
    }
}
