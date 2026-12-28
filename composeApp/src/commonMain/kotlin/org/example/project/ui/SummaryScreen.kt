package org.example.project.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.example.project.model.BudgetCycle
import org.example.project.model.BudgetPeriod
import org.example.project.model.BudgetStatus
import org.example.project.model.CategorySummary
import org.example.project.ui.components.BounceSurface
import org.example.project.ui.components.BudgetOverviewCard
import org.example.project.ui.components.YearStepper
import org.example.project.ui.components.CategoryGlyph
import org.example.project.ui.components.categoryGlyphKind
import org.example.project.ui.effects.rememberPressBounce
import org.example.project.ui.theme.AmberBrown
import org.example.project.ui.theme.AppShapes
import org.example.project.ui.theme.ChartDustyBlue
import org.example.project.ui.theme.ChartMutedPlum
import org.example.project.ui.theme.ChartSoftRose
import org.example.project.ui.theme.ExpenseTerracotta
import org.example.project.ui.theme.GoldenYellow
import org.example.project.ui.theme.IncomeGreen
import org.example.project.ui.theme.SageBright
import org.example.project.ui.theme.SageGreen
import org.example.project.util.FormatUtils
import org.example.project.viewmodel.SummaryEvent
import org.example.project.viewmodel.SummaryViewModel
import org.example.project.viewmodel.createSummaryViewModel

// Appended to, never reordered: existing categories keep whatever color they were already
// assigned (by load order) once a household crosses 6 categories.
private val CategoryBarColors = listOf(
    GoldenYellow,
    SageGreen,
    AmberBrown,
    IncomeGreen,
    ExpenseTerracotta,
    SageBright,
    ChartDustyBlue,
    ChartMutedPlum,
    ChartSoftRose,
)

/**
 * Below this width the Summary header stacks its actions under the title. Sized just above the
 * common small-phone logical width (375dp: iPhone 13 mini, SE) so those devices stack.
 */
private val StackedHeaderWidth = 400.dp

private fun colorForIndex(index: Int): Color = CategoryBarColors[index % CategoryBarColors.size]

/** "—" for nothing spent, otherwise the whole-peso amount. */
private fun formatAmount(amount: Double): String =
    if (amount == 0.0) "—" else FormatUtils.money(amount)

private fun abbreviateAmount(amount: Double): String = when {
    amount == 0.0 -> "—"
    amount >= 1_000_000 -> {
        val m = amount / 1_000_000
        val whole = m.toLong()
        val dec = ((m - whole) * 10).toLong()
        "${if (dec == 0L) "$whole" else "$whole.$dec"}M"
    }
    amount >= 1_000 -> "${(amount / 1_000).toLong()}K"
    else -> "${amount.toLong()}"
}

// ─── Screen entry ────────────────────────────────────────────────────────────

/**
 * The spending summary as a full nav screen (it used to be a [ModalBottomSheet] launched
 * from the chat). [bottomPadding] reserves room under the scroll content so the floating
 * nav pill never covers the last category row.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SummaryScreen(
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    onOpenBudgets: (() -> Unit)? = null,
    onOpenPaymentStatus: (() -> Unit)? = null,
    viewModel: SummaryViewModel = createSummaryViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    // Bars (one total per month) or Trend (one curvy line per category) — just a display mode,
    // so it lives here rather than round-tripping through the ViewModel. Hoisted above the
    // content so the header's hint line can switch with it instead of staying generic.
    var trendMode by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        SummaryHeader(
            trendMode = trendMode,
            onEditBudgets = onOpenBudgets,
            onOpenPaymentStatus = onOpenPaymentStatus,
        )

        // Pull down to reload — no refresh button; the content stays visible while it reloads.
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = { viewModel.onEvent(SummaryEvent.Refresh) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            when {
                uiState.isLoading -> SummaryLoading()
                uiState.error != null -> SummaryError(
                    message = uiState.error!!,
                    onRetry = { viewModel.onEvent(SummaryEvent.Refresh) },
                )
                uiState.categories.isEmpty() -> SummaryEmpty()
                else -> SummaryContent(
                    trendMode = trendMode,
                    onTrendModeChange = { trendMode = it },
                    categories = uiState.categories,
                    cycle = uiState.cycle,
                    year = uiState.year,
                    isCurrentYear = uiState.isCurrentYear,
                    canGoBack = uiState.canGoBack,
                    onYearChange = { viewModel.onEvent(SummaryEvent.YearSelected(it)) },
                    periods = uiState.periods,
                    selectedPeriod = uiState.selectedPeriod,
                    totalBudgetByPeriod = uiState.totalBudgetByPeriod,
                    selectedCategory = uiState.selectedCategory,
                    categoryGroups = uiState.categoryGroups,
                    actionError = uiState.actionError,
                    onPeriodSelected = { viewModel.onEvent(SummaryEvent.PeriodSelected(it)) },
                    onMonthSelected = { viewModel.onEvent(SummaryEvent.MonthSelected(it)) },
                    onCategoryTapped = { viewModel.onEvent(SummaryEvent.CategoryTapped(it)) },
                    onCategoriesCombined = { source, into ->
                        viewModel.onEvent(SummaryEvent.CategoriesCombined(source, into))
                    },
                    onUngroupRequested = { viewModel.onEvent(SummaryEvent.UngroupRequested(it)) },
                    onSetBudget = onOpenBudgets,
                )
            }
            Spacer(Modifier.height(bottomPadding))
        }
        }
    }

    uiState.pendingUngroup?.let { main ->
        AlertDialog(
            onDismissRequest = { viewModel.onEvent(SummaryEvent.UngroupDismissed) },
            shape = AppShapes.card,
            title = { Text("Ungroup categories?", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = "\"$main\" and the categories folded into it go back to their own tiles.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.onEvent(SummaryEvent.UngroupConfirmed) }) {
                    Text("Ungroup", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.onEvent(SummaryEvent.UngroupDismissed) }) { Text("Cancel") }
            },
        )
    }
}

// ─── Content ─────────────────────────────────────────────────────────────────

@Composable
private fun SummaryContent(
    /** Bars or Trend — hoisted to [SummaryScreen] so the header's hint can switch with it. */
    trendMode: Boolean,
    onTrendModeChange: (Boolean) -> Unit,
    categories: List<CategorySummary>,
    /** Whether the user budgets per cut-off or per month — decides the chips and the copy. */
    cycle: BudgetCycle,
    /** The calendar year on screen: the chart's twelve bars are this year's months. */
    year: Int,
    isCurrentYear: Boolean,
    canGoBack: Boolean,
    onYearChange: (Int) -> Unit,
    periods: List<BudgetPeriod>,
    selectedPeriod: BudgetPeriod?,
    totalBudgetByPeriod: Map<String, Double>,
    /** The tile whose figures the chart and card show; null = every category added up. */
    selectedCategory: String?,
    /** Expense categories folded under a Main category's tile (hold-and-slide combine). */
    categoryGroups: Map<String, List<String>>,
    /** The last combine/ungroup failure, shown inline above the tiles until the next attempt. */
    actionError: String?,
    onPeriodSelected: (String) -> Unit,
    onMonthSelected: (String) -> Unit,
    /** Tapped a tile: focus the chart on it, or tapped the focused one again to go back to the total. */
    onCategoryTapped: (String) -> Unit,
    /** Held [source]'s tile and slid it onto [into]'s. */
    onCategoriesCombined: (source: String, into: String) -> Unit,
    /** Held a Main category's tile — the caller asks "ungroup?" before calling back to confirm. */
    onUngroupRequested: (main: String) -> Unit,
    onSetBudget: (() -> Unit)?,
) {
    // Stable accent per category (by load order), shared by the selector chips, the trend
    // chart, and the breakdown — so a category keeps the same colour everywhere it appears.
    val categoryColors = remember(categories) {
        categories.mapIndexed { i, c -> c.category to colorForIndex(i) }.toMap()
    }
    // Spend per cut-off across every category, keyed by period id.
    val periodTotals = remember(categories, periods) {
        periods.associate { period -> period.id to categories.sumOf { it.spentIn(period.id) } }
    }

    // A Main category's summary already holds everything folded into it, so focusing one charts
    // the combined total.
    val activeCategory = categories.firstOrNull { it.category == selectedCategory }

    // Amounts are per cut-off everywhere; the chart just aggregates them into one bar per
    // calendar month, which is far easier to scan than two cramped bars per month.
    val periodAmounts = activeCategory?.spendByPeriod ?: periodTotals
    fun budgetOf(period: BudgetPeriod): Double =
        activeCategory?.budgetFor(period.id) ?: (totalBudgetByPeriod[period.id] ?: 0.0)

    val monthsInOrder = remember(periods) { periods.groupBy { it.monthKey } }
    val monthBars = remember(monthsInOrder, periodAmounts) {
        monthsInOrder.map { (key, inMonth) ->
            MonthBar(
                key = key,
                label = inMonth.first().monthLabel,
                amount = inMonth.sumOf { periodAmounts[it.id] ?: 0.0 },
            )
        }
    }
    // One curvy line per category for Trend mode — buckets already carry a Main's combined
    // total (SpendingBuckets folds its members in upstream), so a combined category just
    // shows up here as a single line, same as everywhere else. Categories with nothing spent
    // all year are left out so the legend doesn't fill up with flat zero lines.
    val trendSeries = remember(categories, monthsInOrder, categoryColors) {
        categories.filter { it.totalSpent > 0.0 }.map { c ->
            TrendSeries(
                category = c.category,
                color = categoryColors[c.category] ?: SageGreen,
                values = monthsInOrder.values.map { inMonth -> inMonth.sumOf { c.spentIn(it.id) } },
            )
        }
    }

    // The periods of the month on screen — the chips that pick which one the card describes.
    val monthPeriods = selectedPeriod?.let { monthsInOrder[it.monthKey] }.orEmpty()
    // Bars are monthly, so the reference line is too: the month's period budgets added up.
    val monthBudget = monthPeriods.sumOf(::budgetOf)

    val chartBudget = selectedPeriod?.let(::budgetOf) ?: 0.0
    val chartAccent = activeCategory?.let { categoryColors[it.category] } ?: MaterialTheme.colorScheme.primary

    val selectedTotal = selectedPeriod?.let { periodAmounts[it.id] } ?: periodAmounts.values.sum()

    // Past years need the year spelled out; "Sep 16–30" alone would be ambiguous.
    val periodLabel = selectedPeriod?.let { p -> if (isCurrentYear) p.label else "${p.label} $year" }
    val cardTitle = buildString {
        if (activeCategory != null) append("${activeCategory.category} · ")
        append(periodLabel?.let { "$it budget" } ?: "$year")
    }

    // Remaining budget is the headline; spend sits beside it. A budget only applies to a single
    // period, so "all periods" shows spend alone. The cut-off chips sit inside the card, right
    // above the figures they switch.
    BudgetOverviewCard(
        title = cardTitle,
        status = BudgetStatus(spent = selectedTotal, budget = chartBudget),
        showRemaining = selectedPeriod != null,
        periodNoun = cycle.noun,
        // Opens the same Budgets screen whether or not a category is focused — there's no
        // category-specific budget flow from here, so the CTA stays honest either way, and a
        // focused category with no budget gets an actionable prompt instead of an empty card.
        onSetBudget = onSetBudget,
        // Only worth showing when there's a choice to make — never when budgeting monthly.
        selector = if (monthPeriods.size > 1) {
            {
                CutOffChips(
                    periods = monthPeriods,
                    selectedId = selectedPeriod?.id,
                    onSelected = onPeriodSelected,
                )
            }
        } else {
            null
        },
        modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
    )

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        YearStepper(
            year = year,
            canGoBack = canGoBack,
            // Later years can't have entries yet, so forward stops at the current one.
            canGoForward = !isCurrentYear,
            onYearChange = onYearChange,
        )
        ChartModeToggle(
            trend = trendMode,
            onChange = onTrendModeChange,
        )
    }

    if (trendMode) {
        ChartCard {
            CategoryTrendChart(
                monthKeys = monthBars.map { it.key },
                monthLabels = monthBars.map { it.label },
                series = trendSeries,
                selectedMonthKey = selectedPeriod?.monthKey,
                selectedCategory = activeCategory?.category,
                onMonthSelected = onMonthSelected,
            )
        }
        Spacer(Modifier.height(10.dp))
        TrendLegend(
            series = trendSeries,
            monthKeys = monthBars.map { it.key },
            selectedMonthKey = selectedPeriod?.monthKey,
            selectedCategory = activeCategory?.category,
            categoryGroups = categoryGroups,
            onCategoryTapped = onCategoryTapped,
        )
        ScrollForCategoriesHint()
    } else {
        ChartCard {
            MonthBarChart(
                months = monthBars,
                selectedMonthKey = selectedPeriod?.monthKey,
                budget = monthBudget,
                selectedBarColor = chartAccent,
                onMonthSelected = onMonthSelected,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TotalChip(
                isSelected = activeCategory == null,
                onClick = { selectedCategory?.let(onCategoryTapped) },
            )
        }
        if (monthBudget > 0) {
            BudgetLegend(budget = monthBudget)
        }
    }

    Spacer(Modifier.height(20.dp))

    CategoryBreakdown(
        categories = categories,
        selectedPeriodId = selectedPeriod?.id,
        selectedCategory = activeCategory?.category,
        categoryColors = categoryColors,
        categoryGroups = categoryGroups,
        actionError = actionError,
        onCategoryTapped = onCategoryTapped,
        onCategoriesCombined = onCategoriesCombined,
        onUngroupRequested = onUngroupRequested,
    )

    Spacer(Modifier.height(8.dp))
}

/**
 * The rounded surface the Bars/Trend chart sits in — same card chrome as [BudgetOverviewCard],
 * so the chart reads as its own section rather than floating loose on the screen background.
 * The legend/budget-line caption underneath stays outside it, same as the mockup this followed.
 */
@Composable
private fun ChartCard(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(AppShapes.card)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(top = 16.dp, bottom = 10.dp),
    ) {
        content()
    }
}

// ─── Bar chart ───────────────────────────────────────────────────────────────

private val ChartHeight = 172.dp
// Bar fill uses 70% of chart height; top 30% is reserved for labels + breathing room
private const val BarAreaFraction = 0.70f
// Bottom margin inside each bar column (month label height ≈ 18dp + 5dp spacer)
private val BarBottomPad = 23.dp
// Top margin inside each bar column (amount label height ≈ 14dp + 3dp spacer)
private val BarTopPad = 17.dp
// Dash pattern for the budget reference line — constant, allocated once at class-load time.
private val BudgetLineDash = PathEffect.dashPathEffect(floatArrayOf(12f, 6f))

/** One chart bar: a calendar month's total spend. */
@Immutable
private data class MonthBar(val key: String, val label: String, val amount: Double)

@Composable
private fun MonthBarChart(
    months: List<MonthBar>,
    selectedMonthKey: String?,
    /** The selected month's budget (its cut-offs added up); 0 hides the reference line. */
    budget: Double,
    selectedBarColor: Color,
    onMonthSelected: (String) -> Unit,
) {
    val maxActual = months.maxOfOrNull { it.amount }?.takeIf { it > 0 } ?: 1.0
    val maxY = maxOf(maxActual, budget).takeIf { it > 0 } ?: 1.0
    val budgetFraction = if (budget > 0) (budget / maxY).toFloat() else -1f

    val budgetLineColor = MaterialTheme.colorScheme.secondary

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(ChartHeight)
            .padding(horizontal = 16.dp)
            .pointerInput(months) {
                if (months.isEmpty()) return@pointerInput
                awaitEachGesture {
                    // Respond to both tap (down) and drag without any minimum distance
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val idx = (down.position.x / size.width * months.size)
                        .toInt().coerceIn(0, months.lastIndex)
                    onMonthSelected(months[idx].key)

                    do {
                        val event = awaitPointerEvent()
                        val pos = event.changes.firstOrNull()?.position ?: break
                        val dragIdx = (pos.x / size.width * months.size)
                            .toInt().coerceIn(0, months.lastIndex)
                        onMonthSelected(months[dragIdx].key)
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        if (budgetFraction > 0f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val bottomPad = BarBottomPad.toPx()
                val topPad = BarTopPad.toPx()
                val barDrawingArea = size.height - topPad - bottomPad
                val lineY = size.height - bottomPad - (budgetFraction * barDrawingArea * BarAreaFraction)
                drawLine(
                    color = budgetLineColor.copy(alpha = 0.55f),
                    start = Offset(0f, lineY),
                    end = Offset(size.width, lineY),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = BudgetLineDash,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Bottom,
        ) {
            months.forEachIndexed { index, month ->
                BarColumn(
                    index = index,
                    month = month,
                    fraction = (month.amount / maxY).toFloat(),
                    isSelected = month.key == selectedMonthKey,
                    selectedColor = selectedBarColor,
                )
            }
        }
    }
}

@Composable
private fun RowScope.BarColumn(
    index: Int,
    month: MonthBar,
    fraction: Float,
    isSelected: Boolean,
    selectedColor: Color,
) {
    // Grow each bar up from the baseline, staggered left-to-right on first load — the
    // data "arrives" rather than appearing fully formed (Monarch Money's chart intro).
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(index * 45L)
        started = true
    }
    val animatedFraction by animateFloatAsState(
        targetValue = if (started) fraction * BarAreaFraction else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "bar_${month.key}",
    )

    // Animate the accent so switching category/mode re-tints the selected bar smoothly
    // rather than snapping between palette colours.
    val barColor by animateColorAsState(
        targetValue = if (isSelected) selectedColor
                      else MaterialTheme.colorScheme.surfaceContainerHighest,
        animationSpec = tween(220),
        label = "barColor_${month.key}",
    )
    val labelColor = if (isSelected) selectedColor
                     else MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        Text(
            text = if (isSelected) abbreviateAmount(month.amount) else "",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = labelColor,
            fontSize = 9.sp,
            maxLines = 1,
        )

        Spacer(Modifier.height(3.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth(0.55f)
                .fillMaxHeight(animatedFraction)
                .clip(AppShapes.pill)
                .background(barColor),
        )

        Spacer(Modifier.height(5.dp))

        Text(
            text = month.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
            color = labelColor,
            fontSize = 10.sp,
            maxLines = 1,
        )
    }
}

// ─── Bars / Trend toggle ──────────────────────────────────────────────────────

@Composable
private fun ChartModeToggle(trend: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(AppShapes.pill)
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        listOf(false to "Bars", true to "Trend").forEach { (value, label) ->
            val selected = value == trend
            BounceSurface(
                onClick = { onChange(value) },
                shape = AppShapes.pill,
                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                pressedScale = 0.94f,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ─── Trend chart (per category, curvy) ────────────────────────────────────────

/** One category's line: its monthly totals, aligned to the chart's month columns. */
@Immutable
private data class TrendSeries(val category: String, val color: Color, val values: List<Double>)

/**
 * Turns a dot-to-dot list of points into a smooth Catmull-Rom-ish curve (cubic Bezier
 * segments through every point, tension 1/6) — a gentle curve rather than a sharp zigzag.
 */
private fun smoothPath(points: List<Offset>): Path {
    val path = Path()
    if (points.isEmpty()) return path
    path.moveTo(points[0].x, points[0].y)
    for (i in 0 until points.size - 1) {
        val p0 = points[(i - 1).coerceAtLeast(0)]
        val p1 = points[i]
        val p2 = points[i + 1]
        val p3 = points[(i + 2).coerceAtMost(points.size - 1)]
        path.cubicTo(
            p1.x + (p2.x - p0.x) / 6f, p1.y + (p2.y - p0.y) / 6f,
            p2.x - (p3.x - p1.x) / 6f, p2.y - (p3.y - p1.y) / 6f,
            p2.x, p2.y,
        )
    }
    return path
}

/**
 * One curvy line per category, each one bouncing up into place on arrival (staggered spring,
 * same little-jump-then-settle feel as the bars) instead of just snapping into view. Tap or
 * drag a month to pin a guide line there — [TrendLegend] below prints that month's numbers.
 */
@Composable
private fun CategoryTrendChart(
    monthKeys: List<String>,
    monthLabels: List<String>,
    series: List<TrendSeries>,
    selectedMonthKey: String?,
    selectedCategory: String?,
    onMonthSelected: (String) -> Unit,
) {
    if (series.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxWidth().height(ChartHeight),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Nothing to trend yet",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    // A big-spending category squashes small ones flat against the baseline on a shared scale.
    // Tapping one to focus it (same gesture as everywhere else) re-scales to *that* line's own
    // max instead — a "tap to zoom" rather than a pinch, since nothing else in the app pinches.
    val focusedMax = selectedCategory?.let { sel -> series.firstOrNull { it.category == sel }?.values?.maxOrNull() }
    val maxY = (focusedMax ?: series.flatMap { it.values }.maxOrNull() ?: 0.0).takeIf { it > 0.0 } ?: 1.0
    val guideColor = MaterialTheme.colorScheme.outlineVariant

    // The year's single biggest month for a single category — worth a callout so a dramatic
    // bump doesn't just sit there unexplained. Hidden once a *different* category is focused,
    // since the chart then rescales to that line's own max and the peak line is dimmed anyway.
    val peak = remember(series) {
        series.flatMap { line -> line.values.mapIndexed { i, v -> Triple(line, i, v) } }
            .maxByOrNull { it.third }
            ?.takeIf { it.third > 0.0 }
    }
    val showPeak = peak != null && (selectedCategory == null || selectedCategory == peak.first.category)

    // Each line grows up from the baseline into its real shape with a little spring overshoot,
    // staggered by category so they arrive one after another rather than all at once.
    val riseFractions = series.mapIndexed { index, line ->
        var started by remember(line.category) { mutableStateOf(false) }
        LaunchedEffect(line.category) {
            delay(index * 70L)
            started = true
        }
        animateFloatAsState(
            targetValue = if (started) 1f else 0f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
            label = "trend_${line.category}",
        ).value
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(ChartHeight)
            .padding(horizontal = 16.dp)
            .pointerInput(monthKeys) {
                if (monthKeys.isEmpty()) return@pointerInput
                fun indexAt(x: Float) = (x / size.width * monthKeys.size).toInt().coerceIn(0, monthKeys.lastIndex)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    onMonthSelected(monthKeys[indexAt(down.position.x)])
                    do {
                        val event = awaitPointerEvent()
                        val pos = event.changes.firstOrNull()?.position ?: break
                        onMonthSelected(monthKeys[indexAt(pos.x)])
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (monthKeys.isEmpty()) return@Canvas
            val bottomPad = BarBottomPad.toPx()
            val topPad = BarTopPad.toPx()
            val drawHeight = size.height - topPad - bottomPad
            val colWidth = size.width / monthKeys.size
            fun xAt(i: Int) = (i + 0.5f) * colWidth
            fun yAt(value: Double, rise: Float) =
                size.height - bottomPad - ((value / maxY).toFloat() * drawHeight * rise)

            selectedMonthKey?.let { key ->
                val i = monthKeys.indexOf(key)
                if (i >= 0) {
                    drawLine(
                        color = guideColor,
                        start = Offset(xAt(i), topPad * 0.3f),
                        end = Offset(xAt(i), size.height - bottomPad),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = BudgetLineDash,
                    )
                }
            }

            // Focusing a small category re-scales past the big ones' own values (see maxY
            // above), which would otherwise poke out past the top edge — clip it off cleanly.
            clipRect {
                series.forEachIndexed { s, line ->
                    val rise = riseFractions[s]
                    val focused = selectedCategory == null || selectedCategory == line.category
                    val points = line.values.mapIndexed { i, v -> Offset(xAt(i), yAt(v, rise)) }
                    drawPath(
                        path = smoothPath(points),
                        color = line.color.copy(alpha = if (focused) 0.9f else 0.25f),
                        style = Stroke(
                            width = (if (selectedCategory == line.category) 3.dp else 2.dp).toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                    points.forEach { p ->
                        drawCircle(
                            color = line.color.copy(alpha = if (focused) 1f else 0.3f),
                            radius = TrendPointRadius.toPx() * rise,
                            center = p,
                        )
                    }
                }
            }
        }

        if (showPeak) {
            val (peakLine, peakIndex, peakValue) = peak
            val density = LocalDensity.current
            val widthPx = with(density) { maxWidth.toPx() }
            val heightPx = with(density) { maxHeight.toPx() }
            val colWidth = widthPx / monthKeys.size
            val peakX = (peakIndex + 0.5f) * colWidth
            val bottomPad = with(density) { BarBottomPad.toPx() }
            val topPad = with(density) { BarTopPad.toPx() }
            val peakY = heightPx - bottomPad - ((peakValue / maxY).toFloat() * (heightPx - topPad - bottomPad))
            var bubbleSize by remember { mutableStateOf(IntSize.Zero) }

            Box(
                modifier = Modifier
                    .onGloballyPositioned { bubbleSize = it.size }
                    .offset {
                        val gap = with(density) { 6.dp.toPx() }
                        val x = (peakX - bubbleSize.width / 2f)
                            .coerceIn(0f, (widthPx - bubbleSize.width).coerceAtLeast(0f))
                        val y = (peakY - bubbleSize.height - gap).coerceAtLeast(0f)
                        IntOffset(x.roundToInt(), y.roundToInt())
                    }
                    .clip(AppShapes.pill)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .border(1.dp, peakLine.color, AppShapes.pill)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "Spike: ${peakLine.category} · ${monthLabels.getOrElse(peakIndex) { "" }}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = peakLine.color,
                    maxLines = 1,
                )
            }
        }

        // Sits in the same bottom strip the canvas already padded for (BarBottomPad), one label
        // per column, lined up under its line — same spot the bar chart prints its month names.
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Bottom,
        ) {
            monthLabels.forEachIndexed { i, label ->
                val isSelected = monthKeys.getOrNull(i) == selectedMonthKey
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    color = if (isSelected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

private val TrendPointRadius = 3.dp

/**
 * "Back to everything" chip — tapping a category tile/chip focuses the chart and budget card
 * on just that one, and this is the explicit way back to the combined total, rather than relying
 * on the less discoverable "tap the same one again to deselect" gesture.
 */
@Composable
private fun TotalChip(isSelected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(AppShapes.pill)
            .background(
                if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                else MaterialTheme.colorScheme.surfaceContainer,
            )
            .then(
                if (isSelected) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, AppShapes.pill) else Modifier,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text(
            text = "Total",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Colored chips, one per category — a chip's own tinted background carries its color, rather
 * than relying on a small glyph swatch inside a dense text row, so a glance at the legend is
 * enough to match a chip to its line even when two categories' names run long. Biggest-first so
 * the eye lands on what matters most; tap a chip to focus/zoom that line, same as tapping its
 * tile in the breakdown below.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrendLegend(
    series: List<TrendSeries>,
    monthKeys: List<String>,
    selectedMonthKey: String?,
    selectedCategory: String?,
    /** Expense categories folded under a Main category — shows a "+N" badge, same as its tile. */
    categoryGroups: Map<String, List<String>>,
    onCategoryTapped: (String) -> Unit,
) {
    // A pinned month (tap/drag on the chart) prints its number on each chip — showing every
    // point's number at once would be a wall of digits on a phone screen.
    val selectedIndex = selectedMonthKey?.let { monthKeys.indexOf(it) }?.takeIf { it >= 0 }
    val sorted = remember(series, selectedIndex) {
        series.sortedByDescending { line -> selectedIndex?.let { line.values[it] } ?: line.values.sum() }
    }

    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TotalChip(
            isSelected = selectedCategory == null,
            onClick = { selectedCategory?.let(onCategoryTapped) },
        )
        sorted.forEach { line ->
            val isFocused = selectedCategory == line.category
            val focused = selectedCategory == null || isFocused
            val amount = selectedIndex?.let { line.values[it] }
            val isZero = amount == 0.0
            val memberCount = categoryGroups[line.category]?.size ?: 0

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .alpha(if (isZero) 0.55f else 1f)
                    .clip(AppShapes.pill)
                    .background(if (isFocused) line.color.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainer)
                    .then(
                        if (isFocused) Modifier.border(1.5.dp, line.color, AppShapes.pill) else Modifier,
                    )
                    .clickable { onCategoryTapped(line.category) }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
            ) {
                CategoryGlyph(kind = categoryGlyphKind(line.category), color = line.color, size = 14.dp)
                Text(
                    text = line.category,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isFocused) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (focused) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (memberCount > 0) {
                    Box(
                        modifier = Modifier
                            .clip(AppShapes.pill)
                            .background(line.color.copy(alpha = 0.18f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = "+$memberCount",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = line.color,
                            fontSize = 9.sp,
                        )
                    }
                }
                if (amount != null) {
                    Text(
                        text = abbreviateAmount(amount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * A gentle, self-dismissing-feeling bounce pointing at the category tiles below — the trend
 * legend's chips can wrap to several rows, pushing the tile grid further off-screen than the
 * bar chart's single-line legend did, so this makes clear there's more to scroll to.
 */
@Composable
private fun ScrollForCategoriesHint() {
    val transition = rememberInfiniteTransition(label = "scrollHint")
    val bob by transition.animateFloat(
        initialValue = 0f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(tween(700), repeatMode = RepeatMode.Reverse),
        label = "scrollHintBob",
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Categories below",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "⌄",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.graphicsLayer { translationY = bob },
        )
    }
}

// ─── Cut-off chips ───────────────────────────────────────────────────────────

/**
 * Picks which half of the charted month — 1st–15th or 16th–end — the budget card and the
 * breakdown describe. Budgets and spending are per cut-off even though the chart shows months.
 */
@Composable
private fun CutOffChips(
    periods: List<BudgetPeriod>,
    selectedId: String?,
    onSelected: (String) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        periods.forEach { period ->
            val selected = period.id == selectedId
            BounceSurface(
                onClick = { onSelected(period.id) },
                shape = AppShapes.pill,
                color = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceContainer,
                pressedScale = 0.94f,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                modifier = Modifier.heightIn(min = 32.dp),
            ) {
                Text(
                    text = period.rangeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ─── Budget legend ────────────────────────────────────────────────────────────

@Composable
private fun BudgetLegend(budget: Double) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Dashed line swatch (matches the chart budget line = secondary/sage)
        val swatchColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
        Canvas(modifier = Modifier.size(width = 20.dp, height = 2.dp)) {
            drawRoundRect(
                color = swatchColor,
                size = Size(size.width, size.height),
                cornerRadius = CornerRadius(50f),
            )
        }
        Text(
            text = "Budget  ${formatAmount(budget)} / mo",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ─── Category breakdown ───────────────────────────────────────────────────────

/**
 * Press-and-hold, then drag: the held tile's pointer is followed until it lifts. Unlike
 * `detectDragGesturesAfterLongPress` it also reports whether the finger actually travelled, so a
 * hold that never moved can mean something else (ungroup a Main), and it swallows the lifting
 * touch so the tile's own tap doesn't fire on release.
 *
 * Positions are local to the tile this modifier sits on. Meant to be the *innermost* pointer
 * modifier (after `clickable`) so it sees — and can consume — events before the tap does.
 */
private fun Modifier.holdAndDrag(
    key: Any,
    onDragStart: (position: Offset) -> Unit,
    onDrag: (position: Offset) -> Unit,
    onDragEnd: (moved: Boolean) -> Unit,
    onDragCancel: () -> Unit,
): Modifier = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        onDragStart(held.position)
        var travelled = 0f
        val lifted = drag(held.id) { change ->
            travelled += change.positionChange().getDistance()
            onDrag(change.position)
            change.consume()
        }
        if (lifted) {
            currentEvent.changes.forEach { if (it.changedToUp()) it.consume() }
            onDragEnd(travelled > viewConfiguration.touchSlop)
        } else {
            onDragCancel()
        }
    }
}

@Composable
internal fun CategoryBreakdown(
    categories: List<CategorySummary>,
    /** The selected cut-off, or null for every charted one (no budget comparison then). */
    selectedPeriodId: String?,
    /** The tile the chart is focused on, if any — drawn highlighted with its budget pills open. */
    selectedCategory: String?,
    categoryColors: Map<String, Color>,
    /** Expense categories folded under a Main category's tile (hold-and-slide combine). */
    categoryGroups: Map<String, List<String>>,
    /** The last combine/ungroup failure, shown inline above the tiles until the next attempt. */
    actionError: String?,
    onCategoryTapped: (String) -> Unit,
    onCategoriesCombined: (source: String, into: String) -> Unit,
    onUngroupRequested: (main: String) -> Unit,
) {
    fun spent(c: CategorySummary) = if (selectedPeriodId != null) c.spentIn(selectedPeriodId) else c.totalSpent
    fun budget(c: CategorySummary) = if (selectedPeriodId != null) c.budgetFor(selectedPeriodId) else 0.0
    fun count(c: CategorySummary) = if (selectedPeriodId != null) c.countIn(selectedPeriodId) else c.totalCount

    // Most-used category first (by transaction count); ties fall back to biggest spend.
    val sorted = remember(categories, selectedPeriodId) {
        categories.sortedWith(
            compareByDescending<CategorySummary> { count(it) }.thenByDescending { spent(it) }
        )
    }
    val maxAmount = sorted.maxOfOrNull { spent(it) }?.takeIf { it > 0 } ?: 1.0

    // Drag-to-combine state, shared across the whole grid: every tile reports its own bounds (in
    // this Box's local space) so the dragged one can be hit-tested against the rest, and a ghost
    // chip can float above them at the drag point.
    var gridOrigin by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val tileBounds = remember { mutableStateMapOf<String, Rect>() }
    var dragSource by remember { mutableStateOf<String?>(null) }
    var dragPoint by remember { mutableStateOf(Offset.Zero) }
    var dropTarget by remember { mutableStateOf<String?>(null) }

    // A tile that vanished (folded into a Main, renamed, deleted) must stop being a drop target.
    LaunchedEffect(sorted) {
        val live = sorted.map { it.category }.toSet()
        tileBounds.keys.retainAll(live)
    }

    fun moveDrag(source: String, local: Offset) {
        val origin = tileBounds[source]?.topLeft ?: return
        dragPoint = origin + local
        dropTarget = tileBounds.entries
            .firstOrNull { (other, bounds) -> other != source && bounds.contains(dragPoint) }
            ?.key
    }

    fun endDrag() {
        dragSource = null
        dropTarget = null
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { gridOrigin = it },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Tap a category to chart it · hold and drag one onto another to combine",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            if (actionError != null) {
                Text(
                    text = actionError,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }

            // A 2-up grid of tiles rather than a list — each tile carries its own category glyph,
            // so the grid reads as a dashboard rather than a ledger.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sorted.withIndex().chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pair.forEach { (index, summary) ->
                            val category = summary.category
                            val amount = spent(summary)
                            val members = categoryGroups[category].orEmpty()
                            val isMain = members.isNotEmpty()
                            CategoryTile(
                                index = index,
                                category = category,
                                amount = amount,
                                fallbackFraction = (amount / maxAmount).toFloat(),
                                budget = budget(summary),
                                barColor = categoryColors[category] ?: colorForIndex(index),
                                isSelected = category == selectedCategory,
                                members = members,
                                isBeingDragged = category == dragSource,
                                isDropTarget = category == dropTarget,
                                onTap = { onCategoryTapped(category) },
                                modifier = Modifier
                                    .weight(1f)
                                    .onGloballyPositioned { coords ->
                                        gridOrigin?.let { origin -> tileBounds[category] = origin.localBoundingBoxOf(coords) }
                                    },
                                // Applied inside the tile, after its tap handler (see holdAndDrag).
                                gestureModifier = Modifier.holdAndDrag(
                                    key = category to isMain,
                                    onDragStart = { local ->
                                        dropTarget = null
                                        dragSource = category
                                        moveDrag(category, local)
                                    },
                                    onDrag = { local -> moveDrag(category, local) },
                                    onDragEnd = { moved ->
                                        val target = dropTarget
                                        endDrag()
                                        when {
                                            target != null -> onCategoriesCombined(category, target)
                                            // Held a Main without dragging it anywhere: offer to break it up.
                                            !moved && isMain -> onUngroupRequested(category)
                                        }
                                    },
                                    onDragCancel = ::endDrag,
                                ),
                            )
                        }
                        if (pair.size < 2) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        dragSource?.let { source ->
            DraggedTileGhost(
                category = source,
                color = categoryColors[source] ?: MaterialTheme.colorScheme.primary,
                point = dragPoint,
                originalSize = tileBounds[source]?.size ?: Size(480f, 420f),
            )
        }
    }
}

private const val DragGhostScale = 0.6f // 3/5 of the tile's own footprint, once picked up.

/**
 * The tile's own card — shrunk to [DragGhostScale] of its footprint — follows the finger while
 * held and dragged onto another one, rather than morphing into an unrelated pill shape: it should
 * still read as "the same card", just lifted.
 */
@Composable
private fun DraggedTileGhost(category: String, color: Color, point: Offset, originalSize: Size) {
    val density = LocalDensity.current
    val width = with(density) { (originalSize.width * DragGhostScale).toDp() }
    val height = with(density) { (originalSize.height * DragGhostScale).toDp() }

    // Starts at the tile's full size and eases down to the 3/5-scale box right as it's picked up.
    var shrunk by remember(category) { mutableStateOf(false) }
    LaunchedEffect(category) { shrunk = true }
    val scale by animateFloatAsState(
        targetValue = if (shrunk) 1f else 1f / DragGhostScale,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "dragGhostScale",
    )

    Box(
        modifier = Modifier
            .size(width, height)
            .graphicsLayer {
                translationX = point.x - width.toPx() / 2f
                translationY = point.y - height.toPx() / 2f
                shadowElevation = 12f
                scaleX = scale
                scaleY = scale
            }
            .clip(AppShapes.card)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .border(1.5.dp, color, AppShapes.card),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(8.dp),
        ) {
            CategoryGlyph(kind = categoryGlyphKind(category), color = color, size = 18.dp)
            Text(
                text = category,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CategoryTile(
    index: Int,
    category: String,
    amount: Double,
    fallbackFraction: Float,
    budget: Double,
    barColor: Color,
    /** The chart is focused on this tile: it's ringed and its budget pills are open. */
    isSelected: Boolean,
    /** Non-empty when this is a Main category: the other categories folded into its tile. */
    members: List<String>,
    /** Currently being held and slid onto another tile — fades out while its ghost follows the finger. */
    isBeingDragged: Boolean,
    /** Another tile is being dragged and is currently held over this one — a combine would land here. */
    isDropTarget: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    /** Hold-and-drag handling; applied after the tap handler so it can claim the touch first. */
    gestureModifier: Modifier = Modifier,
) {
    val hasBudget = budget > 0.0
    val isOverBudget = hasBudget && amount > budget
    val remaining = budget - amount

    val targetFraction = if (hasBudget) (amount / budget).toFloat().coerceAtMost(1f)
                         else fallbackFraction

    // Fill each progress bar from empty, staggered across the grid so the breakdown reads
    // as curated rather than dumped — same intro language as the month bars above.
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(index * 35L)
        started = true
    }
    val animatedFraction by animateFloatAsState(
        targetValue = if (started) targetFraction else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "cat_$category",
    )

    val overflowColor = MaterialTheme.colorScheme.error
    val remainingColor = MaterialTheme.colorScheme.secondary

    // A held tile fades toward transparent (its ghost carries the visual) and a tile a drag is
    // hovering over swells and rings in the accent colour — "drop it here" without any text.
    val tileAlpha by animateFloatAsState(if (isBeingDragged) 0.25f else 1f, label = "tileAlpha")
    val tileScale by animateFloatAsState(
        targetValue = if (isDropTarget) 1.04f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "tileScale",
    )

    val bounce = rememberPressBounce(pressedScale = 0.97f)
    Column(
        modifier = modifier
            .then(bounce.modifier)
            .graphicsLayer {
                alpha = tileAlpha
                scaleX = tileScale
                scaleY = tileScale
            }
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium,
                )
            )
            .clip(AppShapes.card)
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.5f))
            .then(
                when {
                    isDropTarget -> Modifier.border(2.dp, barColor, AppShapes.card)
                    isSelected -> Modifier.border(1.5.dp, barColor.copy(alpha = 0.7f), AppShapes.card)
                    else -> Modifier
                }
            )
            .clickable(
                interactionSource = bounce.interactionSource,
                indication = null,
                onClick = onTap,
            )
            .then(gestureModifier)
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(AppShapes.pill)
                    .background(barColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                CategoryGlyph(kind = categoryGlyphKind(category), color = barColor, size = 18.dp)
            }
            // A Main category's badge: how many other categories are folded in. Holding this tile
            // without dragging asks to ungroup.
            if (members.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .clip(AppShapes.pill)
                        .background(barColor.copy(alpha = 0.16f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = "+${members.size}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = barColor,
                        fontSize = 10.sp,
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Text(
            text = category,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (members.isNotEmpty()) {
            Text(
                text = "incl. ${members.joinToString(", ")}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        AnimatedVisibility(
            visible = isSelected,
            enter = fadeIn(spring(stiffness = Spring.StiffnessMedium)) +
                    expandVertically(
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium,
                        ),
                    ),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(140)),
        ) {
            Row(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(AppShapes.pill)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = if (hasBudget) abbreviateAmount(budget) else "—",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Medium,
                        fontSize = 9.sp,
                    )
                }
                if (hasBudget) {
                    BudgetStatusPill(
                        remaining = remaining,
                        isOver = isOverBudget,
                        remainingColor = remainingColor,
                        overColor = overflowColor,
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(AppShapes.pill)
                .background(
                    if (hasBudget) barColor.copy(alpha = 0.14f)
                    else MaterialTheme.colorScheme.surfaceContainerHighest
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animatedFraction)
                    .clip(AppShapes.pill)
                    .background(
                        if (isOverBudget) overflowColor.copy(alpha = 0.85f)
                        else barColor.copy(alpha = 0.85f)
                    ),
            )
            if (isOverBudget) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(4.dp)
                        .fillMaxHeight()
                        .clip(AppShapes.pill)
                        .background(overflowColor),
                )
            }
        }
    }
}

@Composable
private fun BudgetStatusPill(
    remaining: Double,
    isOver: Boolean,
    remainingColor: Color,
    overColor: Color,
) {
    val label = if (isOver) "${abbreviateAmount(-remaining)} over"
                else "${abbreviateAmount(remaining)} left"
    val color = if (isOver) overColor else remainingColor

    Box(
        modifier = Modifier
            .clip(AppShapes.pill)
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.Medium,
            fontSize = 9.sp,
        )
    }
}

// ─── Header ──────────────────────────────────────────────────────────────────

/**
 * Title plus up to three action pills, laid out to fit the device.
 *
 * On a roomy screen they share one row. Below [StackedHeaderWidth] the pills drop to a row of
 * their own: three pills plus a serif title on one line leaves the title ~120dp on a small phone
 * (iPhone 13 mini and friends), which is narrow enough that "Spending Summary" breaks mid-word.
 * Giving the title the full width costs one row of height and keeps every action reachable —
 * better than shrinking the type or hiding actions behind an overflow menu.
 */
@Composable
private fun SummaryHeader(
    trendMode: Boolean,
    onEditBudgets: (() -> Unit)?,
    onOpenPaymentStatus: (() -> Unit)?,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val stacked = maxWidth < StackedHeaderWidth

        if (stacked) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SummaryHeaderTitle(trendMode)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SummaryHeaderActions(
                        onEditBudgets = onEditBudgets,
                        onOpenPaymentStatus = onOpenPaymentStatus,
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) { SummaryHeaderTitle(trendMode) }
                SummaryHeaderActions(
                    onEditBudgets = onEditBudgets,
                    onOpenPaymentStatus = onOpenPaymentStatus,
                )
            }
        }
    }
}

@Composable
private fun SummaryHeaderTitle(trendMode: Boolean) {
    Column {
        Text(
            text = "Spending Summary",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = if (trendMode) "Tap a legend chip to zoom in · tap a month to pin it"
                   else "Tap a month · pull down to refresh",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The pills themselves — no Row/Column scope needed, so both layouts can host them. */
@Composable
private fun SummaryHeaderActions(
    onEditBudgets: (() -> Unit)?,
    onOpenPaymentStatus: (() -> Unit)?,
) {
    if (onOpenPaymentStatus != null) {
        HeaderActionPill(
            label = "Payments",
            color = ExpenseTerracotta,
            onClick = onOpenPaymentStatus,
        )
    }
    if (onEditBudgets != null) {
        HeaderActionPill(
            label = "Budgets",
            color = MaterialTheme.colorScheme.primary,
            onClick = onEditBudgets,
        )
    }
}

@Composable
private fun HeaderActionPill(label: String, color: Color, onClick: () -> Unit) {
    BounceSurface(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp),
        shape = AppShapes.pill,
        color = MaterialTheme.colorScheme.surfaceContainer,
        pressedScale = 0.92f,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = color,
            maxLines = 1,
        )
    }
}

// ─── Empty / loading / error ─────────────────────────────────────────────────

@Composable
private fun SummaryLoading() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(240.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = "Loading summary…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SummaryError(message: String, onRetry: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "Couldn't load summary",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            BounceSurface(
                onClick = onRetry,
                shape = AppShapes.field,
                color = MaterialTheme.colorScheme.primary,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(
                    text = "Try again",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

@Composable
private fun SummaryEmpty() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Nothing to summarise yet.\nLog an expense from the + tab and it shows up here.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
