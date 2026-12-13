package com.chs.htz.lyrics.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Message;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.widget.Scroller;

import com.chs.htz.lyrics.LyricsReader;
import com.chs.htz.lyrics.model.LyricsInfo;
import com.chs.htz.lyrics.model.LyricsLineInfo;
import com.chs.htz.lyrics.utils.ColorUtils;
import com.chs.htz.lyrics.utils.LyricsUtils;
import com.chs.htz.lyrics.utils.TimeUtils;

import java.util.List;
import java.util.TreeMap;

/**
 * @Description: 多行歌词:歌词行号和view所在位置关联,Scroller只做动画处理，不去移动view
 * @param:
 * @return:
 * @throws
 * @author: chaihuasong
 * @date: 2018-04-21 20:28
 */
public class ManyLyricsView extends AbstractLrcView {

    /**
     * 初始
     */
    private final int TOUCHEVENTSTATUS_INIT = 0;

    /**
     * 滑动越界
     */
    private final int TOUCHEVENTSTATUS_OVERSCROLL = 1;
    /**
     * 快速滑动
     */
    private final int TOUCHEVENTSTATUS_FLINGSCROLL = 2;

    /**
     * 触摸状态
     */
    private volatile int mTouchEventStatus = TOUCHEVENTSTATUS_INIT;

    /////////////////////////////////////////////////
    /**
     * 画时间线指示器
     ***/
    private Paint mPaintIndicator;
    /**
     * 画线
     */
    private Paint mPaintLine;

    /**
     * 画线颜色
     */
    private int mPaintLineColor = Color.WHITE;

    /**
     * 绘画播放按钮
     */
    private Paint mPaintPlay;

    /**
     * 播放按钮区域字体大小
     */
    private int mPlayRectSize = 32;
    /**
     * 判断view是点击还是移动的距离
     */
    private int mTouchSlop;
    /**
     *
     */
    private Scroller mScroller;
    /**
     * Y轴移动的时间
     */
    private int mDuration = 500;
    private volatile int mScrollAnimationToken = 0;

    ///////////////////////////////////////////////////
    /**
     * 歌词在Y轴上的偏移量
     */
    private float mOffsetY = 0;
    /**
     * 视图y中间
     */
    private float mCentreY = 0;

    private boolean mIsTopMode = true;
    private boolean mTopAnchorInitialized = false;
    /**
     * 暂停时用户翻阅歌词后，保持当前查看位置，不要滚回播放行。
     * 再次播放时再回到当前句。
     */
    private volatile boolean mHoldUserOffset = false;
    /**
     * 点播放按钮时，指示线落在一句的第几行折行上。
     * 整句比视图高时，回位要对准这一行，不能拉回句首。
     */
    private volatile int mPinnedLineNum = -1;
    private volatile int mPinnedSplitIndex = 0;

    /**
     * 颜色渐变梯度
     */
    private int mMaxAlpha = 255;
    private int mMinAlpha = 50;
    // 渐变的高度
    private int mShadeHeight = 0;
    /**
     * 记录手势
     */
    private VelocityTracker mVelocityTracker;
    private int mMaximumVelocity;
    private int mMinimumVelocity;
    // 用于判断拦截
    private int mInterceptX = 0;
    private int mInterceptY = 0;
    /**
     * 触摸最后一次的坐标
     */
    private int mLastY;
    /**
     * 是否直接拦截
     */
    private volatile boolean mIsTouchIntercept = false;
    /**
     * 手指已经松开，但还没回到播放行。这段时间不要跟着进度把画面拉走。
     */
    private volatile boolean mBrowsingLyrics = false;
    /**
     * 回到播放行的最晚时间。定时消息丢了就靠它兜底，避免字幕停在翻阅位置。
     */
    private volatile long mResumeNotBeforeMs = 0;
    /**
     * 已经有一次回位滚动在排队，别每帧再发一次把前一次取消掉。
     */
    private volatile boolean mRealignPosted = false;
    private static final float REALIGN_THRESHOLD_PX = 40f;

    /**
     * 是否允许触摸
     */
    private boolean mTouchAble = true;

    /**
     * 是否绘画时间线
     */
    private boolean mIsDrawIndicator = true;

    //////////////////////////////////////////////////////

    /**
     * 还原歌词视图
     */
    private final int RESETLRCVIEW = 1;
    /**
     *
     */
    private int mResetDuration = 3000;

    private String currentText;

    /**
     * 行高度累计缓存，避免每帧重复计算
     * mLineHeightCache[i] = 第i行的起始Y坐标
     */
    private int[] mLineHeightCache;
    private boolean mLineHeightCacheValid = false;

    /**
     * Handler处理滑动指示器隐藏和歌词滚动到当前播放的位置
     */
    private Handler mHandler = new Handler() {
        @Override
        public void handleMessage(Message msg) {
            switch (msg.what) {
                case RESETLRCVIEW:
                    if (mIsTouchIntercept) {
                        // 手指又按上了，等这次松手重新计时
                        break;
                    }
                    // computeScrollOffset() 在结束那一帧也会返回 true，而且 setFinalY 会把 finished 重新打开。
                    // 用它判断“还在滑”会把回位一次次推迟，触摸标记清不掉，字幕就停在播放行上。
                    if (!mScroller.isFinished()
                            && SystemClock.uptimeMillis() < mResumeNotBeforeMs + 1500) {
                        mHandler.sendEmptyMessageDelayed(RESETLRCVIEW, 100);
                        break;
                    }
                    if (getLrcPlayerStatus() != LRCPLAYERSTATUS_PLAY) {
                        // 没在播放：停在用户正在看的位置，下次播放再回到当前句
                        mBrowsingLyrics = false;
                        mResumeNotBeforeMs = 0;
                        mIsTouchIntercept = false;
                        mTouchEventStatus = TOUCHEVENTSTATUS_INIT;
                        mRealignPosted = false;
                        if (mTopAnchorInitialized) {
                            mIsTopMode = false;
                        }
                        mHoldUserOffset = true;
                        mScroller.forceFinished(true);
                        invalidateView();
                    } else {
                        resumeFollowingPlayback();
                    }
                    break;
            }
        }
    };

    /**
     * 手动滑动结束后回到当前播放句，并让后续句子继续跟着走。
     * 行号按播放时间现算，不用滑动开始时冻住的旧行号。
     */
    private void resumeFollowingPlayback() {
        if (mIsTouchIntercept) {
            // 手指还按着，这次回位让给松手后的那次
            if (mBrowsingLyrics) {
                scheduleResumeToPlayback();
            }
            return;
        }
        mBrowsingLyrics = false;
        mHoldUserOffset = false;
        mIsTouchIntercept = false;
        mTouchEventStatus = TOUCHEVENTSTATUS_INIT;
        mResumeNotBeforeMs = 0;
        mRealignPosted = false;
        if (mTopAnchorInitialized) {
            mIsTopMode = false;
        }
        mScroller.forceFinished(true);
        updateViewLocked();
        invalidateView();
    }

    private void scheduleResumeToPlayback() {
        mResumeNotBeforeMs = SystemClock.uptimeMillis() + mResetDuration;
        mHandler.removeMessages(RESETLRCVIEW);
        mHandler.sendEmptyMessageDelayed(RESETLRCVIEW, mResetDuration);
    }

    /**
     * 歌词快进事件
     */
    private OnLrcClickListener mOnLrcClickListener;
    /**
     * 指示器
     */
    private OnIndicatorListener mOnIndicatorListener;

    public ManyLyricsView(Context context) {
        super(context);
        init(context);
    }

    public ManyLyricsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    /**
     * @throws
     * @Description: 初始
     * @param:
     * @return:
     * @author: chaihuasong
     * @date: 2018-04-21 9:08
     */
    private void init(Context context) {
        // 初始化
        mScroller = new Scroller(context, new LinearInterpolator());
        mTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        final ViewConfiguration configuration = ViewConfiguration.get(getContext());
        mMinimumVelocity = configuration.getScaledMinimumFlingVelocity();
        mMaximumVelocity = configuration.getScaledMaximumFlingVelocity();

        // 画时间指示器
        mPaintIndicator = new Paint();
        mPaintIndicator.setDither(true);
        mPaintIndicator.setAntiAlias(true);

        // 画线
        mPaintLine = new Paint();
        mPaintLine.setDither(true);
        mPaintLine.setAntiAlias(true);
        mPaintLine.setStyle(Paint.Style.FILL);

        // 绘画播放按钮
        mPaintPlay = new Paint();
        mPaintPlay.setDither(true);
        mPaintPlay.setAntiAlias(true);
        mPaintPlay.setStrokeWidth(2);

        setGotoSearchTextColor(Color.WHITE);
        setGotoSearchTextPressedColor(ColorUtils.parserColor("#0288d1"));

        // 获取屏幕宽度
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        Display display = wm.getDefaultDisplay();
        DisplayMetrics displayMetrics = new DisplayMetrics();
        display.getMetrics(displayMetrics);
        int screensWidth = displayMetrics.widthPixels;

        // 设置歌词的最大宽度
        int textMaxWidth = screensWidth / 3 * 2;
        setTextMaxWidth(textMaxWidth);

        // 设置画笔大小
        mPaintIndicator.setTextSize(mPlayRectSize);
        mPaintLine.setTextSize(mPlayRectSize);
        mPaintPlay.setTextSize(mPlayRectSize);
    }

    @Override
    protected void onDrawLrcView(Canvas canvas) {
        if (mShadeHeight == 0) {
            mShadeHeight = getHeight() / 4;
        }
        // 首帧锚定：用 ascent 计算顶部 baseline，避免第一句被“顶出去”
        if (mIsTopMode && !mTopAnchorInitialized && getHeight() > 0) {
            Paint paintHL = getPaintHL();
            Paint.FontMetrics fm = paintHL.getFontMetrics();
            float hlTextHeight = LyricsUtils.getTextHeight(paintHL);
            float topBaseline = getPaddingTop() - fm.ascent;                 // ★ 关键修正
            float centerY = (getHeight() + hlTextHeight) * 0.5f;             // 保持原公式
            float firstLineHeightY = getLineAtHeightY(0);

            float anchorOffset = centerY + firstLineHeightY - topBaseline;   // 让第0行落在顶部 baseline
            mOffsetY = anchorOffset;
            mScroller.setFinalY((int) mOffsetY);
            mScroller.forceFinished(true);
            mTopAnchorInitialized = true;
        }
        drawManyLrcView(canvas);
    }

    @Override
    protected void updateView(long playProgress) {
        updateManyLrcView(playProgress);
    }

    /**
     * 绘画歌词
     *
     * @param canvas
     */
    private void drawManyLrcView(Canvas canvas) {
        // 获取数据
        TreeMap<Integer, LyricsLineInfo> lrcLineInfos = getLrcLineInfos();
        Paint paint = getPaint();              // 普通行画笔
        Paint paintHL = getPaintHL();          // 高亮行画笔
        Paint extraLrcPaint = getExtraLrcPaint();
        int lyricsLineNum = getLyricsLineNum();
        if (lyricsLineNum < 0) lyricsLineNum = 0;

        int splitLyricsLineNum = getSplitLyricsLineNum();
        int splitLyricsWordIndex = getSplitLyricsWordIndex();
        float spaceLineHeight = getSpaceLineHeight();
        float lyricsWordHLTime = getLyricsWordHLTime();

        // 度量
        final Paint.FontMetrics fmNorm = paint.getFontMetrics();
        final float normTextHeight = LyricsUtils.getTextHeight(paint);
        final float hlTextHeight   = LyricsUtils.getTextHeight(paintHL);
        final float lineHeight     = normTextHeight + spaceLineHeight;

        // 顶部/中心参考线
        final float topBaselineRaw = getPaddingTop() - fmNorm.top;      // 使用普通画笔的 top 作为更保守的顶部基线
        final float startBaseline  = Math.max(topBaselineRaw, lineHeight); // ★关键：确保首行Y >= lineHeight，避免被 drawDownLyrics 跳过
        final float centerY        = (getHeight() + hlTextHeight) * 0.5f;

        // 累计高度（基于数据结构）
        final float firstLineY = getLineAtHeightY(0);
        final float curLineY   = getLineAtHeightY(lyricsLineNum);

        // ========== 顶部模式：从第0行开始逐行向下绘制 ==========
        if (mIsTopMode
                && getHeight() > 0
                && lrcLineInfos != null
                && !lrcLineInfos.isEmpty()
                && mTouchEventStatus == TOUCHEVENTSTATUS_INIT
                && !mIsTouchIntercept
                && !mBrowsingLyrics) {

            float nextY = startBaseline;  // ★ 用修正后的起始 baseline

            for (int i = 0; i < lrcLineInfos.size(); i++) {
                LyricsLineInfo lineInfo = lrcLineInfos.get(i);
                if (lineInfo == null) continue;
                List<LyricsLineInfo> splits = lineInfo.getSplitLyricsLineInfos();
                if (splits == null || splits.isEmpty()) continue;
                int   hlSplit = (i == lyricsLineNum) ? splitLyricsLineNum   : -1;
                int   hlWord  = (i == lyricsLineNum) ? splitLyricsWordIndex : -2;
                float hlTime  = (i == lyricsLineNum) ? lyricsWordHLTime     : -1;

                nextY = drawDownLyrics(canvas, paint, paintHL, splits,
                        hlSplit, hlWord, spaceLineHeight, hlTime,
                        nextY);
            }

            // 在“从首行开始”的排布下，当前行的屏幕 Y
            final float curYFromTop = startBaseline + (curLineY - firstLineY);

            // 达到中心线时切回原逻辑（无跳变）
            if (curYFromTop >= centerY - 1f) {
                mIsTopMode = false;
                // 使切换后一帧 mCentreY(center) 与当前视觉位置一致：
                // mCentreY = centerY + curLineY - mOffsetY == curYFromTop
                mOffsetY = centerY + curLineY - curYFromTop;
                mScroller.setFinalY((int) mOffsetY);
                // setFinalY 会把 finished 重新设成 false，不补上的话回位逻辑会以为还在滚动
                mScroller.forceFinished(true);
            }

            // 顶部模式下通常不显示指示器
            if (mOnIndicatorListener != null) {
                mOnIndicatorListener.indicatorVisibleToUser(false, -1);
            }
            return; // 顶部模式本帧已绘制完成
        }

        // ========== 非顶部模式：保持原"当前行居中 + 上下分块绘制" ==========
        // 空值检查：如果歌词数据为空，直接返回
        if (lrcLineInfos == null || lrcLineInfos.isEmpty()) {
            return;
        }

        // 浏览（拖动/翻阅）时，指示线对着的那一行整行高亮，替代原来的引导线。
        // 锚定仍用播放行，保证拖动时行滚动连续、高亮行不漂移。
        boolean browsing = mIsTouchIntercept || mBrowsingLyrics || mTouchEventStatus != TOUCHEVENTSTATUS_INIT;
        IndicatorHit browseHit = browsing ? getIndicatorHit(mOffsetY) : null;

        // 边界检查：确保 lyricsLineNum 在有效范围内
        if (lyricsLineNum >= lrcLineInfos.size()) {
            lyricsLineNum = lrcLineInfos.size() - 1;
        }

        mCentreY = centerY + curLineY - mOffsetY;

        // 画当前行
        LyricsLineInfo lyricsLineInfo = lrcLineInfos.get(lyricsLineNum);
        if (lyricsLineInfo == null) {
            return;
        }
        List<LyricsLineInfo> splitLyricsLineInfos = lyricsLineInfo.getSplitLyricsLineInfos();
        if (splitLyricsLineInfos == null || splitLyricsLineInfos.isEmpty()) {
            return;
        }
        // 浏览时播放行画成普通行，高亮让给指示线对着的那一行
        int curSplitLineNum = browsing ? -1 : splitLyricsLineNum;
        int curSplitWordIndex = browsing ? -2 : splitLyricsWordIndex;
        float curWordHLTime = browsing ? -1 : lyricsWordHLTime;
        float lineBottomY = drawDownLyrics(
                canvas, paint, paintHL,
                splitLyricsLineInfos,
                curSplitLineNum, curSplitWordIndex,
                spaceLineHeight, curWordHLTime,
                mCentreY
        );

        // 画当前行之后（向下）
        for (int i = lyricsLineNum + 1; i < lrcLineInfos.size(); i++) {
            LyricsLineInfo down = lrcLineInfos.get(i);
            if (down == null) continue;
            List<LyricsLineInfo> splits = down.getSplitLyricsLineInfos();
            if (splits == null || splits.isEmpty()) continue;
            lineBottomY = drawDownLyrics(
                    canvas, paint, paintHL,
                    splits,
                    -1, -2,
                    spaceLineHeight, -1,
                    lineBottomY
            );
        }

        // 画当前行之前（向上，含额外/翻译/音译）
        float lineTopY = mCentreY;
        for (int i = lyricsLineNum - 1; i >= 0; i--) {
            LyricsLineInfo up = lrcLineInfos.get(i);
            if (up == null) continue;
            List<LyricsLineInfo> splits = up.getSplitLyricsLineInfos();
            if (splits == null || splits.isEmpty()) continue;
            lineTopY = drawUpExtraLyrics(canvas, extraLrcPaint, splits, i, 0, lineTopY);
        }

        // 浏览时把指示线对着的那一行整行高亮，画在最上面覆盖原本的普通绘制
        if (browseHit != null) {
            LyricsLineInfo browseInfo = lrcLineInfos.get(browseHit.lineNum);
            if (browseInfo != null) {
                List<LyricsLineInfo> browseSplits = browseInfo.getSplitLyricsLineInfos();
                if (browseSplits != null && !browseSplits.isEmpty()) {
                    float browseBaseline = centerY + getLineAtHeightY(browseHit.lineNum) - mOffsetY;
                    drawDownLyrics(canvas, paint, paintHL, browseSplits,
                            Integer.MAX_VALUE, -2, spaceLineHeight, -1, browseBaseline);
                }
            }
        }

        // 指示器与时间：浏览时只画时间（引导线、播放按钮已去掉）
        if (browseHit != null) {
            if (mIsDrawIndicator) drawIndicator(canvas, browseHit.startTime);
            if (mOnIndicatorListener != null) {
                mOnIndicatorListener.indicatorVisibleToUser(true, browseHit.startTime);
            }
        } else {
            if (mOnIndicatorListener != null) {
                mOnIndicatorListener.indicatorVisibleToUser(false, -1);
            }
        }
    }

    /**
     * 向下绘画动感歌词
     *
     * @param canvas
     * @param paint
     * @param paintHL
     * @param splitLyricsLineInfos 分隔歌词集合
     * @param splitLyricsLineNum   分隔歌词行索引
     * @param splitLyricsWordIndex 分隔歌词字索引
     * @param spaceLineHeight      空行高度
     * @param lyricsWordHLTime     歌词高亮时间
     * @param fristLineTextY       第一行文字位置
     * @return
     */
    private float drawDownLyrics(Canvas canvas, Paint paint, Paint paintHL, List<LyricsLineInfo> splitLyricsLineInfos, int splitLyricsLineNum, int splitLyricsWordIndex, float spaceLineHeight, float lyricsWordHLTime, float fristLineTextY) {
        // 获取数据
        LyricsReader lyricsReader = getLyricsReader();
        int[] paintColors = getPaintColors();
        int[] paintHLColors = getPaintHLColors();

        float lineBottomY = 0;
        int curLyricsLineNum = splitLyricsLineNum;

        // 歌词和空行高度
        float lineHeight = LyricsUtils.getTextHeight(paint) + spaceLineHeight;
        // 往下绘画歌词
        for (int i = 0; i < splitLyricsLineInfos.size(); i++) {
            String text = splitLyricsLineInfos.get(i).getLineLyrics();
            lineBottomY = fristLineTextY + i * lineHeight;

            // 超出上视图
            if (lineBottomY < lineHeight) {
                continue;
            }
            // 超出下视图
            if (lineBottomY + spaceLineHeight > getHeight()) {
                break;
            }

            // 计算颜色透明度
            int alpha = mMaxAlpha;
            if (lineBottomY < mShadeHeight) {
                alpha = mMaxAlpha - (int) ((mShadeHeight - lineBottomY) * (mMaxAlpha - mMinAlpha) / mShadeHeight);
            } else if (lineBottomY > getHeight() - mShadeHeight) {
                alpha = mMaxAlpha - (int) ((lineBottomY - (getHeight() - mShadeHeight)) * (mMaxAlpha - mMinAlpha) / mShadeHeight);
            }
            alpha = Math.max(alpha, 0);
            paint.setAlpha(alpha);
            paintHL.setAlpha(alpha);

            float textWidth = LyricsUtils.getTextWidth(paint, text);
            float textX = (getWidth() - textWidth) * 0.5f;
            if (i < curLyricsLineNum) {
                LyricsUtils.drawText(canvas, paint, paintColors, text, textX, lineBottomY);
                LyricsUtils.drawText(canvas, paintHL, paintHLColors, text, textX, lineBottomY);
                currentText = text;
            } else if (i == curLyricsLineNum) {
                // 绘画动感歌词
                float lineLyricsHLWidth = LyricsUtils.getLineLyricsHLWidth(lyricsReader.getLyricsType(), paint, splitLyricsLineInfos.get(i), splitLyricsWordIndex, lyricsWordHLTime);
                LyricsUtils.drawDynamicText(canvas, paint, paintHL, paintColors, paintHLColors, text, lineLyricsHLWidth, textX, lineBottomY);
                if (i == 1) currentText += text;
                else currentText = text;
            } else if (i > curLyricsLineNum) {
                LyricsUtils.drawText(canvas, paint, paintColors, text, textX, lineBottomY);
            }
        }
        // 考虑部分歌词越界，导致高度不正确，这里重新获取基本歌词结束后的y轴位置
        lineBottomY = fristLineTextY + lineHeight * (splitLyricsLineInfos.size());
        return lineBottomY;
    }

    /**
     * can't get text in background, use {@link #getText} instead
     * @return currentText
     */
    public String getCurrentText() {
        return currentText;
    }

    /**
     * 绘画向下的额外歌词
     *
     * @param canvas
     * @param paint
     * @param paintHL
     * @param lyricsLineNum
     * @param extraSplitLyricsLineNum
     * @param extraSplitLyricsWordIndex
     * @param extraLrcSpaceLineHeight
     * @param lyricsWordHLTime
     * @param translateLyricsWordHLTime
     * @param lineBottomY
     * @return
     */
    private float drawDownExtraLyrics(Canvas canvas, Paint paint, Paint paintHL, int lyricsLineNum, int extraSplitLyricsLineNum, int extraSplitLyricsWordIndex, float extraLrcSpaceLineHeight, float lyricsWordHLTime, float translateLyricsWordHLTime, float lineBottomY) {
        // 获取数据
        LyricsReader lyricsReader = getLyricsReader();
        int extraLrcStatus = getExtraLrcStatus();
        float spaceLineHeight = getSpaceLineHeight();
        int translateDrawType = getTranslateDrawType();
        List<LyricsLineInfo> translateLrcLineInfos = getTranslateLrcLineInfos();
        List<LyricsLineInfo> transliterationLrcLineInfos = getTransliterationLrcLineInfos();

        if (extraLrcStatus == AbstractLrcView.EXTRALRCSTATUS_SHOWTRANSLATELRC) {
            // 画翻译歌词
            if (translateLrcLineInfos != null && lyricsLineNum < translateLrcLineInfos.size()) {
                LyricsLineInfo translateLine = translateLrcLineInfos.get(lyricsLineNum);
                List<LyricsLineInfo> translateSplitLyricsLineInfos = translateLine != null ? translateLine.getSplitLyricsLineInfos() : null;
                if (translateSplitLyricsLineInfos != null && !translateSplitLyricsLineInfos.isEmpty()) {
                    lineBottomY += extraLrcSpaceLineHeight - spaceLineHeight;
                    if (lyricsReader.getLyricsType() == LyricsInfo.DYNAMIC && extraLrcStatus == AbstractLrcView.EXTRALRCSTATUS_SHOWTRANSLATELRC && translateDrawType == AbstractLrcView.TRANSLATE_DRAW_TYPE_DYNAMIC) {
                        lineBottomY = drawDownLyrics(canvas, paint, paintHL, translateSplitLyricsLineInfos, extraSplitLyricsLineNum, extraSplitLyricsWordIndex, extraLrcSpaceLineHeight, translateLyricsWordHLTime, lineBottomY);
                    } else {
                        int splitLyricsLineNum = -1;
                        if (getTranslateDrawLrcColorType() == AbstractLrcView.TRANSLATE_DRAW_LRC_COLOR_HL) {
                            splitLyricsLineNum = extraSplitLyricsLineNum;
                        }
                        lineBottomY = drawDownLyrics(canvas, paint, paintHL, translateSplitLyricsLineInfos, splitLyricsLineNum, -2, extraLrcSpaceLineHeight, -1, lineBottomY);
                    }
                    lineBottomY += spaceLineHeight - extraLrcSpaceLineHeight;
                }
            }
        } else if (extraLrcStatus == AbstractLrcView.EXTRALRCSTATUS_SHOWTRANSLITERATIONLRC) {
            // 画音译歌词
            if (transliterationLrcLineInfos != null && lyricsLineNum < transliterationLrcLineInfos.size()) {
                LyricsLineInfo transliterationLine = transliterationLrcLineInfos.get(lyricsLineNum);
                List<LyricsLineInfo> transliterationSplitLrcLineInfos = transliterationLine != null ? transliterationLine.getSplitLyricsLineInfos() : null;
                if (transliterationSplitLrcLineInfos != null && !transliterationSplitLrcLineInfos.isEmpty()) {
                    lineBottomY += extraLrcSpaceLineHeight - spaceLineHeight;
                    lineBottomY = drawDownLyrics(canvas, paint, paintHL, transliterationSplitLrcLineInfos, extraSplitLyricsLineNum, extraSplitLyricsWordIndex, extraLrcSpaceLineHeight, lyricsWordHLTime, lineBottomY);
                    lineBottomY += spaceLineHeight - extraLrcSpaceLineHeight;
                }
            }
        }
        return lineBottomY;
    }

    /**
     * 绘画向上的额外歌词
     *
     * @param canvas
     * @param paint
     * @param splitLyricsLineInfos
     * @param lyricsLineNum
     * @param extraLrcSpaceLineHeight
     * @param lineTopY                @return
     */
    private float drawUpExtraLyrics(Canvas canvas, Paint paint, List<LyricsLineInfo> splitLyricsLineInfos, int lyricsLineNum, float extraLrcSpaceLineHeight, float lineTopY) {
        // 获取数据
        int extraLrcStatus = getExtraLrcStatus();
        float spaceLineHeight = getSpaceLineHeight();
        List<LyricsLineInfo> translateLrcLineInfos = getTranslateLrcLineInfos();
        List<LyricsLineInfo> transliterationLrcLineInfos = getTransliterationLrcLineInfos();

        if (extraLrcStatus == AbstractLrcView.EXTRALRCSTATUS_SHOWTRANSLATELRC) {
            // 画翻译歌词
            if (translateLrcLineInfos != null && lyricsLineNum < translateLrcLineInfos.size()) {
                LyricsLineInfo translateLine = translateLrcLineInfos.get(lyricsLineNum);
                List<LyricsLineInfo> translateSplitLyricsLineInfos = translateLine != null ? translateLine.getSplitLyricsLineInfos() : null;
                if (translateSplitLyricsLineInfos != null && !translateSplitLyricsLineInfos.isEmpty()) {
                    lineTopY -= (LyricsUtils.getTextHeight(paint) + spaceLineHeight);
                    lineTopY = drawUpLyrics(canvas, paint, translateSplitLyricsLineInfos, extraLrcSpaceLineHeight, lineTopY);
                    lineTopY -= (LyricsUtils.getTextHeight(paint) + extraLrcSpaceLineHeight);
                    lineTopY = drawUpLyrics(canvas, paint, splitLyricsLineInfos, spaceLineHeight, lineTopY);
                }
            }
        } else if (extraLrcStatus == AbstractLrcView.EXTRALRCSTATUS_SHOWTRANSLITERATIONLRC) {
            // 画音译歌词
            if (transliterationLrcLineInfos != null && lyricsLineNum < transliterationLrcLineInfos.size()) {
                LyricsLineInfo transliterationLine = transliterationLrcLineInfos.get(lyricsLineNum);
                List<LyricsLineInfo> transliterationSplitLrcLineInfos = transliterationLine != null ? transliterationLine.getSplitLyricsLineInfos() : null;
                if (transliterationSplitLrcLineInfos != null && !transliterationSplitLrcLineInfos.isEmpty()) {
                    lineTopY -= (LyricsUtils.getTextHeight(paint) + spaceLineHeight);
                    lineTopY = drawUpLyrics(canvas, paint, transliterationSplitLrcLineInfos, extraLrcSpaceLineHeight, lineTopY);
                    lineTopY -= (LyricsUtils.getTextHeight(paint) + extraLrcSpaceLineHeight);
                    lineTopY = drawUpLyrics(canvas, paint, splitLyricsLineInfos, spaceLineHeight, lineTopY);
                }
            }
        } else {
            lineTopY -= (LyricsUtils.getTextHeight(paint) + spaceLineHeight);
            lineTopY = drawUpLyrics(canvas, paint, splitLyricsLineInfos, spaceLineHeight, lineTopY);
        }
        return lineTopY;
    }

    /**
     * 向上绘画歌词
     *
     * @param canvas
     * @param paint
     * @param splitLyricsLineInfos 分隔歌词集合
     * @param spaceLineHeight      空行高度
     * @param fristLineTextY       第一行文字位置
     * @return
     */
    private float drawUpLyrics(Canvas canvas, Paint paint, List<LyricsLineInfo> splitLyricsLineInfos, float spaceLineHeight, float fristLineTextY) {
        int[] paintColors = getPaintColors();
        float lineTopY = fristLineTextY;
        // 歌词和空行高度
        float lineHeight = LyricsUtils.getTextHeight(paint) + spaceLineHeight;
        for (int i = splitLyricsLineInfos.size() - 1; i >= 0; i--) {
            if (i != splitLyricsLineInfos.size() - 1) {
                lineTopY -= lineHeight;
            }
            // 超出上视图
            if (lineTopY < lineHeight) {
                break;
            }
            // 超出下视图
            if (lineTopY + spaceLineHeight > getHeight()) {
                continue;
            }
            String text = splitLyricsLineInfos.get(i).getLineLyrics();
            // 计算颜色透明度
            int alpha = mMaxAlpha;
            if (lineTopY < mShadeHeight) {
                alpha = mMaxAlpha - (int) ((mShadeHeight - lineTopY) * (mMaxAlpha - mMinAlpha) / mShadeHeight);
            } else if (lineTopY > getHeight() - mShadeHeight) {
                alpha = mMaxAlpha - (int) ((lineTopY - (getHeight() - mShadeHeight)) * (mMaxAlpha - mMinAlpha) / mShadeHeight);
            }
            alpha = Math.max(alpha, 0);
            paint.setAlpha(alpha);
            float textWidth = LyricsUtils.getTextWidth(paint, text);
            float textX = (getWidth() - textWidth) * 0.5f;
            LyricsUtils.drawText(canvas, paint, paintColors, text, textX, lineTopY);
        }
        // 考虑部分歌词越界，导致高度不正确，这里重新获取基本歌词结束后的y轴位置
        lineTopY = fristLineTextY - lineHeight * (splitLyricsLineInfos.size() - 1);
        return lineTopY;
    }

    /**
     * 绘画时间（引导线与播放按钮已去掉，浏览时改为高亮当前行）
     *
     * @param canvas
     */
    private void drawIndicator(Canvas canvas, int startTime) {
        String timeString = TimeUtils.parseMMSSString(startTime);
        int textHeight = LyricsUtils.getTextHeight(mPaintIndicator);
        float textX = 10;
        float textY = (getHeight() + textHeight) / 2;
        canvas.drawText(timeString, textX, textY, mPaintIndicator);
    }

    public void updateTopMode(boolean isTopMode) {
        if (mIsTopMode != isTopMode) {
            Log.d("ManyLyricsView", "updateTopMode: " + mIsTopMode + " -> " + isTopMode
                    + ", attached=" + isAttachedToWindow() + ", hasLrc=" + (getLrcLineInfos() != null)
                    + ", lyricsLineNum=" + getLyricsLineNum());
        }
        mIsTopMode = isTopMode;
    }

    /**
     * 重写play方法，确保播放时自动启用滚动动画
     * @param playProgress 播放进度
     */
    @Override
    public void play(int playProgress) {
        Log.d("ManyLyricsView", "play called: progress=" + playProgress
                + ", mIsTopMode=" + mIsTopMode + ", attached=" + isAttachedToWindow()
                + ", visibility=" + getVisibility() + ", width=" + getWidth() + ", height=" + getHeight());
        boolean resumeFromBrowse = mHoldUserOffset || mBrowsingLyrics;
        mHoldUserOffset = false;
        mBrowsingLyrics = false;
        mResumeNotBeforeMs = 0;
        mHandler.removeMessages(RESETLRCVIEW);
        if (!mIsTouchIntercept) {
            mTouchEventStatus = TOUCHEVENTSTATUS_INIT;
        }
        // 顶部锚点未就绪时不强制退出顶部模式，避免首帧布局切换导致跳变
        if (mTopAnchorInitialized) {
            mIsTopMode = false;
        }
        super.play(playProgress);
        // 翻阅时行号是冻住的，回到播放句交给下一次刷新按当前时间对齐，避免滚到旧行后又停住
        if (resumeFromBrowse) {
            mRealignPosted = false;
        }
    }

    @Override
    public void seekto(int playProgress) {
        // 用户主动跳转（点歌词、拖进度）时跟着走，不再停在翻阅位置
        mHoldUserOffset = false;
        mBrowsingLyrics = false;
        mResumeNotBeforeMs = 0;
        mIsTouchIntercept = false;
        mTouchEventStatus = TOUCHEVENTSTATUS_INIT;
        mHandler.removeMessages(RESETLRCVIEW);
        if (mTopAnchorInitialized) {
            mIsTopMode = false;
        }
        super.seekto(playProgress);
    }

    /**
     * 更新歌词视图
     *
     * @param playProgress
     */
    private void updateManyLrcView(long playProgress) {
        // 回位消息丢了时，到点自己回到播放句，不一直停在翻阅位置
        if (mBrowsingLyrics && !mIsTouchIntercept && mResumeNotBeforeMs > 0
                && SystemClock.uptimeMillis() > mResumeNotBeforeMs + 1500) {
            mResumeNotBeforeMs = 0;
            post(() -> {
                if (getLrcPlayerStatus() == LRCPLAYERSTATUS_PLAY) {
                    resumeFollowingPlayback();
                } else {
                    mBrowsingLyrics = false;
                    mHoldUserOffset = true;
                    mIsTouchIntercept = false;
                    mTouchEventStatus = TOUCHEVENTSTATUS_INIT;
                    if (mTopAnchorInitialized) {
                        mIsTopMode = false;
                    }
                    invalidateView();
                }
            });
            return;
        }
        // 暂停翻阅中不跟随进度把画面拉走；正在触摸时同样保持原位
        if (mIsTouchIntercept || mBrowsingLyrics) return;
        if (mHoldUserOffset) {
            if (getLrcPlayerStatus() != LRCPLAYERSTATUS_PLAY) return;
            mHoldUserOffset = false;
        }
        // 获取数据
        LyricsReader lyricsReader = getLyricsReader();
        TreeMap<Integer, LyricsLineInfo> lrcLineInfos = getLrcLineInfos();
        int lyricsLineNum = getLyricsLineNum();
        if (lyricsReader == null || lrcLineInfos == null || lrcLineInfos.isEmpty()) {
            return;
        }

        // ---------- 顶部模式处理已移至 onDrawLrcView，这里只做滚动控制 ----------

        int newLyricsLineNum = LyricsUtils.getLineNumber(lyricsReader.getLyricsType(), lrcLineInfos, playProgress, lyricsReader.getPlayOffset());
        // 防止newLyricsLineNum为-1
        newLyricsLineNum = Math.max(0, newLyricsLineNum);
        final int oldLine = lyricsLineNum;
        final boolean lineChanged = newLyricsLineNum != oldLine;
        if (lineChanged) {
            lyricsLineNum = newLyricsLineNum;
            setLyricsLineNum(lyricsLineNum);
        }
        // 先算出当前折行，滚动目标才能对准正在唱的那一行，而不是整句的第一行
        updateSplitData(playProgress);

        // 行号先改掉、滚动任务却被取消时，下一帧发现画面还停在旧位置就再滚一次。
        // 只在空闲时补，避免每帧都把正在进行的动画取消掉。
        if (mTouchEventStatus == TOUCHEVENTSTATUS_INIT && !mIsTopMode) {
            final int targetY = getPlaybackScrollY(newLyricsLineNum);
            final boolean idle = !mRealignPosted && mScroller.isFinished();
            final boolean misaligned = Math.abs(mOffsetY - targetY) > REALIGN_THRESHOLD_PX;
            if (lineChanged || (idle && misaligned)) {
                final int lineJump = Math.abs(newLyricsLineNum - (oldLine < 0 ? 0 : oldLine));
                final int duration;
                if (lineJump > 3) {
                    duration = 200;
                } else if (lineJump > 0) {
                    int lineSizeNum = getLineSizeNum(newLyricsLineNum);
                    float speed = mSpeed > 0 ? mSpeed : 1f;
                    duration = Math.min((int) (mDuration / speed * lineSizeNum), 1000);
                } else {
                    duration = mDuration;
                }
                startLineScroll(targetY, duration, oldLine, newLyricsLineNum);
            }
        }
    }

    private void startLineScroll(final int targetY, final int duration, final int fromLine, final int toLine) {
        final int token = ++mScrollAnimationToken;
        mRealignPosted = true;
        boolean posted = post(() -> {
            if (token != mScrollAnimationToken) {
                return;
            }
            mRealignPosted = false;
            if (mTouchEventStatus != TOUCHEVENTSTATUS_INIT || mIsTouchIntercept || mBrowsingLyrics) {
                return;
            }
            int currentY = getCurrentScrollY();
            int deltaY = targetY - currentY;
            if (Math.abs(deltaY) <= 1) {
                mOffsetY = targetY;
                mScroller.setFinalY(targetY);
                mScroller.forceFinished(true);
                invalidate();
                return;
            }
            Log.d("ManyLyricsView", "startLineScroll: lineNum=" + fromLine + "->" + toLine
                    + ", currentY=" + currentY + ", targetY=" + targetY
                    + ", deltaY=" + deltaY + ", duration=" + duration);
            mScroller.forceFinished(true);
            mOffsetY = currentY;
            mScroller.startScroll(0, currentY, 0, deltaY, duration);
            mScrollLogCounter = 0;
            postInvalidateOnAnimation();
        });
        if (!posted) {
            mRealignPosted = false;
        }
    }

    private int getCurrentScrollY() {
        if (!mScroller.isFinished() && mScroller.computeScrollOffset()) {
            return mScroller.getCurrY();
        }
        return Math.round(mOffsetY);
    }

    /**
     * get lyric line with play progress
     * @param playProgress
     * @return lyric text
     */
    public String getText(long playProgress) {
        // 获取数据
        LyricsReader lyricsReader = getLyricsReader();
        TreeMap<Integer, LyricsLineInfo> lrcLineInfos = getLrcLineInfos();
        int newLyricsLineNum = LyricsUtils.getLineNumber(lyricsReader.getLyricsType(), lrcLineInfos, playProgress, lyricsReader.getPlayOffset());
        newLyricsLineNum = Math.max(0, newLyricsLineNum);
        int splitLyricsLineNum = getSplitLyricsLineNum();

        LyricsLineInfo lineInfo = lrcLineInfos.get(newLyricsLineNum);
        if (lineInfo == null) return "";
        List<LyricsLineInfo> splitLyricsLineInfos = lineInfo.getSplitLyricsLineInfos();
        if (splitLyricsLineInfos == null || splitLyricsLineInfos.isEmpty()) return "";
        LyricsLineInfo lyricsLineInfo = splitLyricsLineInfos.get(0);
        if (lyricsLineInfo == null) return "";
        String curLyrics = lyricsLineInfo.getLineLyrics();
        if (splitLyricsLineNum > 0 && splitLyricsLineNum < splitLyricsLineInfos.size()) {
            String lrcRightText = splitLyricsLineInfos.get(splitLyricsLineNum).getLineLyrics();
            return curLyrics + lrcRightText;
        }
        return curLyrics;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int lrcStatus = getLrcStatus();
        if (!mTouchAble || lrcStatus != AbstractLrcView.LRCSTATUS_LRC)
            return true;
        obtainVelocityTracker(event);
        int actionId = event.getActionMasked();
        switch (actionId) {
            case MotionEvent.ACTION_DOWN:
                mLastY = (int) event.getY();
                mInterceptX = (int) event.getX();
                mInterceptY = (int) event.getY();
                mHandler.removeMessages(RESETLRCVIEW);
                mResumeNotBeforeMs = 0;
                // 停掉仍在进行的 fling/滚动，并把位置同步到当前显示处，
                // 否则点按（或接着拖）会落在动画移动过的旧位置
                if (!mScroller.isFinished()) {
                    mOffsetY = mScroller.getCurrY();
                    mScroller.setFinalY((int) mOffsetY);
                }
                break;
            case MotionEvent.ACTION_MOVE:
                int curX = (int) event.getX();
                int curY = (int) event.getY();
                int deltaX = mInterceptX - curX;
                int deltaY = mInterceptY - curY;
                if (mIsTouchIntercept || (Math.abs(deltaY) > mTouchSlop && Math.abs(deltaX) < mTouchSlop)) {
                    mIsTouchIntercept = true;
                    mBrowsingLyrics = true;
                    int dy = mLastY - curY;
                    // 创建阻尼效果
                    float finalY = mOffsetY + dy;
                    if (finalY < getTopOverScrollHeightY() || finalY > getBottomOverScrollHeightY()) {
                        dy = dy / 2;
                        mTouchEventStatus = TOUCHEVENTSTATUS_OVERSCROLL;
                    }
                    mScroller.startScroll(0, mScroller.getFinalY(), 0, dy, 0);
                    invalidateView();
                }
                mLastY = curY;
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                if (actionId == MotionEvent.ACTION_UP && !mIsTouchIntercept) {
                    // 纯点击（本次手势没拖动）：跳到手指点中的那一行。
                    // 不要求 mTouchEventStatus == INIT：fling/越界回弹后状态还没复位时点按也要能跳。
                    jumpToLineAt(event.getY());
                } else if (mIsTouchIntercept || mBrowsingLyrics
                        || mTouchEventStatus != TOUCHEVENTSTATUS_INIT) {
                    // 手指已离开。先放开触摸标记，回位前用 mBrowsingLyrics 保住当前画面。
                    // 只点了一下、没有滑动时不进这里，避免把正在跟随的字幕停住。
                    mIsTouchIntercept = false;
                    mBrowsingLyrics = true;
                    final VelocityTracker velocityTracker = mVelocityTracker;
                    int yVelocity = 0;
                    int xVelocity = 0;
                    if (velocityTracker != null) {
                        velocityTracker.computeCurrentVelocity(1000, mMaximumVelocity);
                        yVelocity = (int) velocityTracker.getYVelocity();
                        xVelocity = (int) velocityTracker.getXVelocity();
                    }
                    if (Math.abs(yVelocity) > mMinimumVelocity) {
                        int startX = 0;
                        int startY = mScroller.getFinalY();
                        int velocityX = -xVelocity;
                        int velocityY = -yVelocity;
                        int minX = 0;
                        int maxX = 0;
                        TreeMap<Integer, LyricsLineInfo> lrcLineInfos = getLrcLineInfos();
                        int lrcSumHeight = lrcLineInfos == null ? 0 : getLineAtHeightY(lrcLineInfos.size());
                        int minY = -getHeight() / 4;
                        int maxY = lrcSumHeight + getHeight() / 4;
                        mScroller.fling(startX, startY, velocityX, velocityY, minX, maxX, minY, maxY);
                        invalidateView();
                        mTouchEventStatus = TOUCHEVENTSTATUS_FLINGSCROLL;
                    } else if (mTouchEventStatus == TOUCHEVENTSTATUS_OVERSCROLL) {
                        resetLrcView();
                    }
                    scheduleResumeToPlayback();
                }
                releaseVelocityTracker();
                mLastY = 0;
                mInterceptX = 0;
                mInterceptY = 0;
                break;
            default:
        }
        return true;
    }

    /**
     * 点击歌词：跳到手指点中的那一行（按屏幕 Y 坐标定位歌词行）。
     *
     * @param tapY 松手时的屏幕 Y 坐标
     */
    private void jumpToLineAt(float tapY) {
        TreeMap<Integer, LyricsLineInfo> lrcLineInfos = getLrcLineInfos();
        if (lrcLineInfos == null || lrcLineInfos.isEmpty()) {
            return;
        }
        // 顶部模式下视图从第0行顶部往下排，非顶部模式下 mOffsetY 对应视图中心，
        // 两种排布的「屏幕 Y → 数据高度偏移」换算不同，分别处理。
        // 文字是画在基线（baseline）上方的，而 getIndicatorHit 的行高是从基线往下算，
        // 所以换算时要补一行文字高度，否则点中的文字会落到上一行。
        Paint paint = getPaint();
        float textHeight = LyricsUtils.getTextHeight(paint);
        float offsetY;
        if (mIsTopMode
                && getHeight() > 0
                && mTouchEventStatus == TOUCHEVENTSTATUS_INIT
                && !mIsTouchIntercept
                && !mBrowsingLyrics) {
            float spaceLineHeight = getSpaceLineHeight();
            float lineHeight = textHeight + spaceLineHeight;
            float startBaseline = Math.max(getPaddingTop() - paint.getFontMetrics().top, lineHeight);
            offsetY = tapY - startBaseline + textHeight;
        } else {
            float hlTextHeight = LyricsUtils.getTextHeight(getPaintHL());
            float centerY = (getHeight() + hlTextHeight) * 0.5f;
            offsetY = mOffsetY + (tapY - centerY) + textHeight;
        }
        IndicatorHit hit = getIndicatorHit(offsetY);
        if (hit == null) {
            return;
        }
        if (hit.splitIndex > 0) {
            mPinnedLineNum = hit.lineNum;
            mPinnedSplitIndex = hit.splitIndex;
        } else {
            mPinnedLineNum = -1;
            mPinnedSplitIndex = 0;
        }
        // 先复位触摸状态再回调：回调里的 seekto 会在子线程更新歌词行，
        // 若此时 mIsTouchIntercept 仍为 true，updateManyLrcView 会直接 return，跳转就丢了
        mHandler.removeMessages(RESETLRCVIEW);
        mResumeNotBeforeMs = 0;
        mBrowsingLyrics = false;
        mHoldUserOffset = false;
        mIsTouchIntercept = false;
        mTouchEventStatus = TOUCHEVENTSTATUS_INIT;
        // 停掉仍在进行的 fling/回弹动画，否则跳转后画面会被旧动画继续拖动
        mScroller.forceFinished(true);
        // 非播放状态下 seekto 不会退出顶部模式，视图仍从第一行画起，看不到跳转效果
        if (mTopAnchorInitialized) {
            mIsTopMode = false;
        }
        invalidateView();
        if (mOnLrcClickListener != null) {
            mOnLrcClickListener.onLrcPlayClicked(hit.startTime + 100);
        }
    }

    /**
     * 判断该行总共有多少行歌词（原始歌词 + 分隔歌词）
     *
     * @param lyricsLineNum
     * @return
     */
    private int getLineSizeNum(int lyricsLineNum) {
        // 防止lyricsLineNum为-1
        if (lyricsLineNum < 0) {
            lyricsLineNum = 0;
        }
        // 获取数据
        TreeMap<Integer, LyricsLineInfo> lrcLineInfos = getLrcLineInfos();
        if (lrcLineInfos == null) {
            return 0;
        }
        int extraLrcStatus = getExtraLrcStatus();
        List<LyricsLineInfo> translateLrcLineInfos = getTranslateLrcLineInfos();
        List<LyricsLineInfo> transliterationLrcLineInfos = getTransliterationLrcLineInfos();

        int lineSizeNum = 0;
        LyricsLineInfo lyricsLineInfo = lrcLineInfos.get(lyricsLineNum);
        if (lyricsLineInfo == null) {
            return 0;
        }
        List<LyricsLineInfo> lyricsLineInfos = lyricsLineInfo.getSplitLyricsLineInfos();
        if (lyricsLineInfos == null) {
            return 0;
        }
        lineSizeNum += lyricsLineInfos.size();

        // 判断是否有翻译歌词或者音译歌词
        if (extraLrcStatus == AbstractLrcView.EXTRALRCSTATUS_SHOWTRANSLATELRC) {
            if (translateLrcLineInfos != null && lyricsLineNum < translateLrcLineInfos.size()) {
                LyricsLineInfo translateLineInfo = translateLrcLineInfos.get(lyricsLineNum);
                if (translateLineInfo != null) {
                    List<LyricsLineInfo> tempTranslateLrcLineInfos = translateLineInfo.getSplitLyricsLineInfos();
                    if (tempTranslateLrcLineInfos != null) {
                        lineSizeNum += tempTranslateLrcLineInfos.size();
                    }
                }
            }
        } else if (extraLrcStatus == AbstractLrcView.EXTRALRCSTATUS_SHOWTRANSLITERATIONLRC) {
            if (transliterationLrcLineInfos != null && lyricsLineNum < transliterationLrcLineInfos.size()) {
                LyricsLineInfo transliterationLineInfo = transliterationLrcLineInfos.get(lyricsLineNum);
                if (transliterationLineInfo != null) {
                    List<LyricsLineInfo> tempTransliterationLrcLineInfos = transliterationLineInfo.getSplitLyricsLineInfos();
                    if (tempTransliterationLrcLineInfos != null) {
                        lineSizeNum += tempTransliterationLrcLineInfos.size();
                    }
                }
            }
        }
        return lineSizeNum;
    }

    /**
     * 获取所在歌词行的高度（优化版：使用缓存）
     *
     * @param lyricsLineNum
     * @return
     */
    private int getLineAtHeightY(int lyricsLineNum) {
        // 防止lyricsLineNum为-1
        if (lyricsLineNum < 0) {
            return 0;
        }

        TreeMap<Integer, LyricsLineInfo> lrcLineInfos = getLrcLineInfos();
        if (lrcLineInfos == null || lrcLineInfos.isEmpty()) {
            return 0;
        }

        // 检查是否可以使用缓存
        if (mLineHeightCacheValid && mLineHeightCache != null &&
                lyricsLineNum < mLineHeightCache.length) {
            return mLineHeightCache[lyricsLineNum];
        }

        // 重建缓存
        buildLineHeightCache();

        // 使用缓存
        if (mLineHeightCache != null && lyricsLineNum < mLineHeightCache.length) {
            return mLineHeightCache[lyricsLineNum];
        }

        return 0;
    }

    /**
     * 构建行高度缓存
     */
    private void buildLineHeightCache() {
        TreeMap<Integer, LyricsLineInfo> lrcLineInfos = getLrcLineInfos();
        if (lrcLineInfos == null || lrcLineInfos.isEmpty()) {
            mLineHeightCache = null;
            mLineHeightCacheValid = false;
            return;
        }

        Paint paint = getPaint();
        Paint extraLrcPaint = getExtraLrcPaint();
        float spaceLineHeight = getSpaceLineHeight();
        float extraLrcSpaceLineHeight = getExtraLrcSpaceLineHeight();
        int extraLrcStatus = getExtraLrcStatus();
        List<LyricsLineInfo> translateLrcLineInfos = getTranslateLrcLineInfos();
        List<LyricsLineInfo> transliterationLrcLineInfos = getTransliterationLrcLineInfos();

        int size = lrcLineInfos.size();
        mLineHeightCache = new int[size + 1]; // 多一个用于存储总高度
        mLineHeightCache[0] = 0;

        int lineAtHeightY = 0;
        for (int i = 0; i < size; i++) {
            mLineHeightCache[i] = lineAtHeightY;

            LyricsLineInfo lyricsLineInfo = lrcLineInfos.get(i);
            if (lyricsLineInfo == null) continue;
            List<LyricsLineInfo> lyricsLineInfos = lyricsLineInfo.getSplitLyricsLineInfos();
            if (lyricsLineInfos == null || lyricsLineInfos.isEmpty()) continue;
            lineAtHeightY += (LyricsUtils.getTextHeight(paint) + spaceLineHeight) * lyricsLineInfos.size();

            if (extraLrcStatus == AbstractLrcView.EXTRALRCSTATUS_SHOWTRANSLATELRC) {
                if (translateLrcLineInfos != null && i < translateLrcLineInfos.size()) {
                    LyricsLineInfo tLine = translateLrcLineInfos.get(i);
                    List<LyricsLineInfo> tempTranslateLrcLineInfos = tLine != null ? tLine.getSplitLyricsLineInfos() : null;
                    if (tempTranslateLrcLineInfos != null) {
                        lineAtHeightY += (LyricsUtils.getTextHeight(extraLrcPaint) + extraLrcSpaceLineHeight) * tempTranslateLrcLineInfos.size();
                    }
                }
            } else if (extraLrcStatus == AbstractLrcView.EXTRALRCSTATUS_SHOWTRANSLITERATIONLRC) {
                if (transliterationLrcLineInfos != null && i < transliterationLrcLineInfos.size()) {
                    LyricsLineInfo tLine = transliterationLrcLineInfos.get(i);
                    List<LyricsLineInfo> tempTransliterationLrcLineInfos = tLine != null ? tLine.getSplitLyricsLineInfos() : null;
                    if (tempTransliterationLrcLineInfos != null) {
                        lineAtHeightY += (LyricsUtils.getTextHeight(extraLrcPaint) + extraLrcSpaceLineHeight) * tempTransliterationLrcLineInfos.size();
                    }
                }
            }
        }
        mLineHeightCache[size] = lineAtHeightY;
        mLineHeightCacheValid = true;
    }

    /**
     * 使缓存失效（字体大小、额外歌词状态改变时调用）
     */
    private void invalidateLineHeightCache() {
        mLineHeightCacheValid = false;
    }

    /**
     * 指示线当前对着的那一行（含折行）。时间用这一行自己的起点，
     * 长句折成多行时不再一律跳回整句开头。
     */
    private IndicatorHit getIndicatorHit(float offsetY) {
        TreeMap<Integer, LyricsLineInfo> lrcLineInfos = getLrcLineInfos();
        if (lrcLineInfos == null || lrcLineInfos.isEmpty()) return null;
        Paint paint = getPaint();
        Paint extraLrcPaint = getExtraLrcPaint();
        float rowHeight = LyricsUtils.getTextHeight(paint) + getSpaceLineHeight();
        if (rowHeight <= 0) rowHeight = 1;
        float extraLrcSpaceLineHeight = getExtraLrcSpaceLineHeight();
        int extraLrcStatus = getExtraLrcStatus();
        List<LyricsLineInfo> translateLrcLineInfos = getTranslateLrcLineInfos();
        List<LyricsLineInfo> transliterationLrcLineInfos = getTransliterationLrcLineInfos();

        float walked = 0;
        IndicatorHit last = null;
        for (int i = 0; i < lrcLineInfos.size(); i++) {
            LyricsLineInfo lyricsLineInfo = lrcLineInfos.get(i);
            if (lyricsLineInfo == null) continue;
            List<LyricsLineInfo> splits = lyricsLineInfo.getSplitLyricsLineInfos();
            if (splits == null || splits.isEmpty()) continue;
            float mainHeight = rowHeight * splits.size();
            float extraHeight = 0;
            if (extraLrcStatus == AbstractLrcView.EXTRALRCSTATUS_SHOWTRANSLATELRC) {
                if (translateLrcLineInfos != null && i < translateLrcLineInfos.size()) {
                    LyricsLineInfo tLine = translateLrcLineInfos.get(i);
                    List<LyricsLineInfo> tempTranslateLrcLineInfos = tLine != null ? tLine.getSplitLyricsLineInfos() : null;
                    if (tempTranslateLrcLineInfos != null) {
                        extraHeight = (LyricsUtils.getTextHeight(extraLrcPaint) + extraLrcSpaceLineHeight) * tempTranslateLrcLineInfos.size();
                    }
                }
            } else if (extraLrcStatus == AbstractLrcView.EXTRALRCSTATUS_SHOWTRANSLITERATIONLRC) {
                if (transliterationLrcLineInfos != null && i < transliterationLrcLineInfos.size()) {
                    LyricsLineInfo tLine = transliterationLrcLineInfos.get(i);
                    List<LyricsLineInfo> tempTransliterationLrcLineInfos = tLine != null ? tLine.getSplitLyricsLineInfos() : null;
                    if (tempTransliterationLrcLineInfos != null) {
                        extraHeight = (LyricsUtils.getTextHeight(extraLrcPaint) + extraLrcSpaceLineHeight) * tempTransliterationLrcLineInfos.size();
                    }
                }
            }
            float end = walked + mainHeight + extraHeight;
            int splitIndex = 0;
            if (end > offsetY || i == lrcLineInfos.size() - 1) {
                float into = offsetY - walked;
                if (into < 0) into = 0;
                splitIndex = (int) (into / rowHeight);
                if (splitIndex >= splits.size()) splitIndex = splits.size() - 1;
                if (splitIndex < 0) splitIndex = 0;
                LyricsLineInfo split = splits.get(splitIndex);
                int startTime = lyricsLineInfo.getStartTime();
                if (split != null && (splitIndex == 0 || split.getStartTime() > startTime)) {
                    startTime = split.getStartTime();
                }
                return new IndicatorHit(i, splitIndex, startTime);
            }
            walked = end;
            last = new IndicatorHit(i, Math.max(0, splits.size() - 1), lyricsLineInfo.getStartTime());
        }
        return last;
    }

    /**
     * 播放跟随的滚动位置。整句比视图矮时仍对齐句首；
     * 放不下时对准当前折行，点播放按钮后也停在指示线对着的那一行。
     */
    private int getPlaybackScrollY(int lineNum) {
        if (lineNum < 0) lineNum = 0;
        int lineStart = getLineAtHeightY(lineNum);
        TreeMap<Integer, LyricsLineInfo> lines = getLrcLineInfos();
        LyricsLineInfo line = lines == null ? null : lines.get(lineNum);
        List<LyricsLineInfo> splits = line == null ? null : line.getSplitLyricsLineInfos();
        int splitCount = splits == null ? 0 : splits.size();
        int splitIndex = 0;
        LyricsReader reader = getLyricsReader();
        // 逐字歌词用播放时间定位折行，点下去之后会跟着唱词往下走。
        // 普通 LRC 折行没有各自的时间，只能记住点击时指示线对着的那一行。
        if (reader != null && reader.getLyricsType() == LyricsInfo.DYNAMIC && splitCount > 1) {
            mPinnedLineNum = -1;
            mPinnedSplitIndex = 0;
            int dynamicSplit = getSplitLyricsLineNum();
            if (dynamicSplit > 0 && dynamicSplit < splitCount) {
                splitIndex = dynamicSplit;
            }
        } else if (mPinnedLineNum == lineNum && mPinnedSplitIndex > 0 && mPinnedSplitIndex < splitCount) {
            splitIndex = mPinnedSplitIndex;
        } else if (mPinnedLineNum != lineNum) {
            mPinnedLineNum = -1;
            mPinnedSplitIndex = 0;
        }
        if (splitIndex <= 0 || splitCount <= 1) return lineStart;
        float rowHeight = LyricsUtils.getTextHeight(getPaint()) + getSpaceLineHeight();
        int lineHeight = Math.round(rowHeight * splitCount);
        if (getHeight() > 0 && lineHeight <= getHeight()) return lineStart;
        int rowOffset = Math.round(splitIndex * rowHeight);
        int maxOffset = Math.max(0, lineHeight - Math.max(getHeight(), 1) / 2);
        if (rowOffset > maxOffset) rowOffset = maxOffset;
        return lineStart + rowOffset;
    }

    private static final class IndicatorHit {
        final int lineNum;
        final int splitIndex;
        final int startTime;

        IndicatorHit(int lineNum, int splitIndex, int startTime) {
            this.lineNum = lineNum;
            this.splitIndex = splitIndex;
            this.startTime = startTime;
        }
    }

    /**
     * @param event
     */
    private void obtainVelocityTracker(MotionEvent event) {
        if (mVelocityTracker == null) {
            mVelocityTracker = VelocityTracker.obtain();
        }
        mVelocityTracker.addMovement(event);
    }

    /**
     * 释放
     */
    private void releaseVelocityTracker() {
        if (mVelocityTracker != null) {
            mVelocityTracker.clear();
            mVelocityTracker.recycle();
            mVelocityTracker = null;
        }
    }

    // 用于减少日志输出频率
    private int mScrollLogCounter = 0;
    private static final int SCROLL_LOG_INTERVAL = 100; // 每100帧输出一次日志（约1.6秒）
    private static final float MIN_OFFSET_CHANGE = 5.0f; // 最小偏移变化阈值

    @Override
    public void computeScroll() {
        super.computeScroll();
        // 更新当前的Y轴偏移量
        if (mScroller.computeScrollOffset()) {
            float oldOffsetY = mOffsetY;
            mOffsetY = mScroller.getCurrY();
            // 优化日志：只在有明显变化时输出（变化超过5像素，或每100帧输出一次且有变化超过1像素）
            float offsetChange = Math.abs(mOffsetY - oldOffsetY);
            mScrollLogCounter++;
            if (offsetChange > 50 || (mScrollLogCounter >= SCROLL_LOG_INTERVAL && offsetChange > MIN_OFFSET_CHANGE)) {
                Log.d("ManyLyricsView", "computeScroll: offsetY " + oldOffsetY + " -> " + mOffsetY
                        + ", currY=" + mScroller.getCurrY() + ", finalY=" + mScroller.getFinalY()
                        + ", isFinished=" + mScroller.isFinished());
                mScrollLogCounter = 0;
            }
            invalidateView();
            // Android 12+ 兼容性：使用多种方式确保动画持续
            postInvalidateOnAnimation();
        } else {
            if (mTouchEventStatus == TOUCHEVENTSTATUS_FLINGSCROLL) {
                resetLrcView();
            }
        }
    }

    /**
     * 还原歌词视图
     */
    private void resetLrcView() {
        if (mOffsetY < 0) {
            int deltaY = -mScroller.getFinalY();
            mScroller.startScroll(0, mScroller.getFinalY(), 0, deltaY, mDuration);
            invalidateView();
        } else if (mOffsetY > getBottomOverScrollHeightY()) {
            TreeMap<Integer, LyricsLineInfo> lrcLineInfos = getLrcLineInfos();
            if (lrcLineInfos == null || lrcLineInfos.isEmpty()) {
                return;
            }
            int deltaY = getLineAtHeightY(lrcLineInfos.size() - 1) - mScroller.getFinalY();
            mScroller.startScroll(0, mScroller.getFinalY(), 0, deltaY, mDuration);
            invalidateView();
        }
    }

    /**
     * 获取底部越界
     *
     * @return
     */
    private float getBottomOverScrollHeightY() {
        TreeMap<Integer, LyricsLineInfo> lrcLineInfos = getLrcLineInfos();
        if (lrcLineInfos == null) return 0;
        return getLineAtHeightY(lrcLineInfos.size());
    }

    /**
     * 获取顶部越界高度
     *
     * @return
     */
    private float getTopOverScrollHeightY() {
        return 0;
    }

    /**
     * 指示线颜色
     *
     * @param mPaintLineColor
     */
    public void setPaintLineColor(int mPaintLineColor) {
        this.mPaintLineColor = mPaintLineColor;
    }

    public void setTouchAble(boolean mTouchAble) {
        this.mTouchAble = mTouchAble;
    }

    /**
     * 初始歌词数据
     */
    public void initLrcData() {
        Log.d("ManyLyricsView", "initLrcData: reset mIsTopMode to true, attached=" + isAttachedToWindow());
        mScrollAnimationToken++;
        mRealignPosted = false;
        mScroller.setFinalY(0);
        mScroller.forceFinished(true);
        mOffsetY = 0;
        mCentreY = 0;
        mTouchEventStatus = TOUCHEVENTSTATUS_INIT;
        mHoldUserOffset = false;
        mBrowsingLyrics = false;
        mIsTouchIntercept = false;
        mResumeNotBeforeMs = 0;
        mPinnedLineNum = -1;
        mPinnedSplitIndex = 0;
        mHandler.removeMessages(RESETLRCVIEW);
        setLyricsLineNum(0);
        mIsTopMode = true;  // ★ 开场启用顶部模式
        mTopAnchorInitialized = false;
        invalidateLineHeightCache();  // 清除行高度缓存
        super.initLrcData();
    }

    /**
     * 设置默认颜色
     *
     * @param paintColor
     */
    public void setPaintColor(int[] paintColor) {
        setPaintColor(paintColor, false);
    }

    /**
     * 设置高亮颜色
     *
     * @param paintHLColor
     */
    public void setPaintHLColor(int[] paintHLColor) {
        setPaintHLColor(paintHLColor, false);
    }

    /**
     * 设置高亮颜色
     *
     * @param paintHLColor     至少两种颜色
     * @param isInvalidateView 是否更新视图
     */
    public void setPaintHLColor(int[] paintHLColor, boolean isInvalidateView) {
        mPaintIndicator.setColor(paintHLColor[0]);
        mPaintPlay.setColor(paintHLColor[0]);
        super.setPaintHLColor(paintHLColor, isInvalidateView);
    }

    public void setPlayPaintColor(int paintHLColor) {
        setPlayPaintColor(paintHLColor, false);
    }

    public void setPlayPaintColor(int paintHLColor, boolean isInvalidateView) {
        mPaintPlay.setColor(paintHLColor);
        if (isInvalidateView) {
            invalidateView();
        }
    }

    /**
     * 设置字体文件
     *
     * @param typeFace
     */
    public void setTypeFace(Typeface typeFace) {
        setTypeFace(typeFace, false);
    }

    /**
     * 设置字体文件
     *
     * @param typeFace
     * @param isInvalidateView 是否更新视图
     */
    public void setTypeFace(Typeface typeFace, boolean isInvalidateView) {
        if (isInvalidateView) {
            setTypeFace(typeFace, false);
            resetScrollerFinalY();
        }
        super.setTypeFace(typeFace, isInvalidateView);
    }

    /**
     * //字体大小、额外歌词显示或者空行大小改变，则对歌词的位置进行修改
     * 重置scroller的finaly
     */
    private void resetScrollerFinalY() {
        mScrollAnimationToken++;
        mRealignPosted = false;
        invalidateLineHeightCache();  // 字体/空行改变，缓存失效
        int lyricsLineNum = getLyricsLineNum();
        if (lyricsLineNum < 0) {
            lyricsLineNum = 0;
        }
        // 字体大小、额外歌词显示或者空行大小改变，则对歌词的位置进行修改
        mOffsetY = getLineAtHeightY(lyricsLineNum);
        mScroller.setFinalY((int) mOffsetY);
        mScroller.forceFinished(true);
    }

    /**
     * 设置空行高度
     *
     * @param spaceLineHeight
     */
    public void setSpaceLineHeight(float spaceLineHeight) {
        setSpaceLineHeight(spaceLineHeight, false);
    }

    /**
     * 设置额外空行高度
     *
     * @param extraLrcSpaceLineHeight
     */
    public void setExtraLrcSpaceLineHeight(float extraLrcSpaceLineHeight) {
        setExtraLrcSpaceLineHeight(extraLrcSpaceLineHeight, false);
    }

    /**
     * 设置额外歌词的显示状态
     *
     * @param extraLrcStatus
     */
    public void setExtraLrcStatus(int extraLrcStatus) {
        super.setExtraLrcStatus(extraLrcStatus);
        resetScrollerFinalY();
        super.setExtraLrcStatus(extraLrcStatus, true);
    }

    /**
     * 设置字体大小
     *
     * @param fontSize
     */
    public void setFontSize(float fontSize) {
        setFontSize(fontSize, false);
    }

    /**
     * 设置字体大小
     *
     * @param fontSize
     * @param isReloadData 是否重新加载数据及刷新界面
     */
    public void setFontSize(float fontSize, boolean isReloadData) {
        if (isReloadData) {
            super.setFontSize(fontSize, false);
            resetScrollerFinalY();
        }
        super.setFontSize(fontSize, isReloadData);
    }

    /**
     * 设置额外字体大小
     *
     * @param extraLrcFontSize
     */
    public void setExtraLrcFontSize(float extraLrcFontSize) {
        setExtraLrcFontSize(extraLrcFontSize, false);
    }

    /**
     * 设置额外字体大小
     *
     * @param extraLrcFontSize
     * @param isReloadData     是否重新加载数据及刷新界面
     */
    public void setExtraLrcFontSize(float extraLrcFontSize, boolean isReloadData) {
        if (isReloadData) {
            super.setExtraLrcFontSize(extraLrcFontSize, false);
            resetScrollerFinalY();
        }
        super.setExtraLrcFontSize(extraLrcFontSize, isReloadData);
    }

    /**
     * 设置歌词解析器
     *
     * @param lyricsReader
     */
    public void setLyricsReader(LyricsReader lyricsReader) {
        invalidateLineHeightCache();  // 清除行高度缓存
        super.setLyricsReader(lyricsReader);
        if (lyricsReader != null && lyricsReader.getLyricsType() == LyricsInfo.DYNAMIC) {
            int extraLrcType = getExtraLrcType();
            // 翻译歌词以动感歌词形式显示
            if (extraLrcType == AbstractLrcView.EXTRALRCTYPE_BOTH || extraLrcType == AbstractLrcView.EXTRALRCTYPE_TRANSLATELRC) {
                super.setTranslateDrawType(AbstractLrcView.TRANSLATE_DRAW_TYPE_DYNAMIC);
            }
        }
        // ★ 关键：重置行号为-1，确保下次updateView时一定会触发滚动动画
        // 因为super.setLyricsReader()内部会调用updateView()并设置lyricsLineNum
        // 如果不重置，后续play()触发的updateView()可能因为行号相同而不触发滚动
        setLyricsLineNum(-1);
        Log.d("ManyLyricsView", "setLyricsReader: reset lyricsLineNum to -1 for animation trigger");
    }

    /**
     * 设置字体大小
     *
     * @param fontSize
     * @param extraFontSize 额外歌词字体
     */
    public void setSize(int fontSize, int extraFontSize) {
        setSize(fontSize, extraFontSize, false);
    }

    /**
     * 设置字体大小
     *
     * @param fontSize
     * @param extraFontSize 额外歌词字体
     * @param isReloadData  是否重新加载数据及刷新界面
     */
    public void setSize(int fontSize, int extraFontSize, boolean isReloadData) {
        if (isReloadData) {
            super.setSize(fontSize, extraFontSize, false);
            resetScrollerFinalY();
        }
        super.setSize(fontSize, extraFontSize, isReloadData);
    }

    /**
     * 是否绘画时间指示器
     *
     * @param isDrawIndicator
     */
    public void setIsDrawIndicator(boolean isDrawIndicator) {
        this.mIsDrawIndicator = isDrawIndicator;
    }

    /**
     * 设置指示器字体大小
     *
     * @param fontSize
     */
    public void setIndicatorFontSize(int fontSize) {
        this.mPlayRectSize = fontSize;
        mPaintIndicator.setTextSize(mPlayRectSize);
        mPaintLine.setTextSize(mPlayRectSize);
        mPaintPlay.setTextSize(mPlayRectSize);
        invalidateView();
    }

    public void setDuration(int duration) {
        this.mDuration = duration;
    }

    /**
     * 设置歌词点击事件
     *
     * @param onLrcClickListener
     */
    public void setOnLrcClickListener(OnLrcClickListener onLrcClickListener) {
        this.mOnLrcClickListener = onLrcClickListener;
    }

    /**
     * 设置指示器监听事件
     * @param onIndicatorListener
     */
    public void setOnIndicatorListener(OnIndicatorListener onIndicatorListener) {
        this.mOnIndicatorListener = onIndicatorListener;
    }

    /**
     * 歌词事件
     */
    public interface OnLrcClickListener {
        /**
         * 歌词快进播放
         *
         * @param progress
         */
        void onLrcPlayClicked(int progress);
    }

    /**
     * 指示器事件
     */
    public interface OnIndicatorListener {
        /**
         * 指示器是否可视
         *
         * @param isVisibleToUser   对用户是否可视
         * @param scrollLrcProgress 滑动时的播放进度
         */
        void indicatorVisibleToUser(boolean isVisibleToUser, int scrollLrcProgress);
    }
}