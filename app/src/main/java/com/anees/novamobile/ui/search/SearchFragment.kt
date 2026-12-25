package com.anees.novamobile.ui.search

import com.anees.novamobile.ui.home.chipBackground
import com.anees.novamobile.ui.common.Parts
import android.view.ViewGroup
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.anees.novamobile.MainActivity
import com.anees.novamobile.R
import com.anees.novamobile.data.local.LocalStore
import com.anees.novamobile.data.model.MediaCard
import com.anees.novamobile.data.repository.MediaRepository
import com.anees.novamobile.ui.common.QuickActions
import com.anees.novamobile.ui.common.TabPage
import com.anees.novamobile.ui.home.HomeViewModel
import com.anees.novamobile.ui.home.MediaCardAdapter
import com.anees.novamobile.ui.home.posterGrid
import kotlinx.coroutines.*

/** Search: system keyboard + mic, results update as you type, Trending and recents when empty. */
class SearchFragment : Fragment(), TabPage {

    private val repo = MediaRepository()
    private val home: HomeViewModel by activityViewModels()
    private var searchJob: Job? = null
    private lateinit var input: EditText
    private lateinit var results: RecyclerView
    private lateinit var title: TextView
    private lateinit var recentBox: View
    private lateinit var skeleton: View
    private lateinit var state: ViewGroup
    private lateinit var recent: LinearLayout
    private lateinit var typeChips: LinearLayout
    /** Results filter: null = everything. Kept while typing, so "anime only" sticks across searches. */
    private var typeFilter: com.anees.novamobile.data.model.MediaType? = null
    private var lastHeader = ""
    private var lastCards: List<MediaCard> = emptyList()

    private val voice = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (r.resultCode == Activity.RESULT_OK && !text.isNullOrBlank()) { input.setText(text); input.setSelection(text.length) }
    }

    override fun onCreateView(inflater: LayoutInflater, c: ViewGroup?, s: Bundle?): View =
        inflater.inflate(R.layout.fragment_search, c, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        input = view.findViewById(R.id.search_input)
        results = view.findViewById(R.id.search_results)
        title = view.findViewById(R.id.results_title)
        recent = view.findViewById(R.id.recent)
        recentBox = view.findViewById(R.id.recent_box)
        skeleton = view.findViewById(R.id.search_skeleton)
        state = view.findViewById(R.id.search_state)
        view.findViewById<View>(R.id.recent_clear).setOnClickListener {
            // Same store LocalStore keeps them in
            it.context.getSharedPreferences("nova", 0).edit().remove("recent_q").apply()
            renderRecent()
        }
        val clear = view.findViewById<View>(R.id.btn_clear)
        results.posterGrid()
        results.itemAnimator = null
        // Scrolling the results hides the keyboard
        results.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) { if (state == RecyclerView.SCROLL_STATE_DRAGGING) hideKeyboard() }
        })

        input.doAfterTextChanged { e ->
            clear.visibility = if (e.isNullOrEmpty()) View.GONE else View.VISIBLE
            showRecent()
            runSearch(e?.toString()?.trim() ?: "", 250)
        }
        input.setOnEditorActionListener { v, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) { runSearch(v.text.toString().trim(), 0); hideKeyboard(); true } else false
        }
        clear.setOnClickListener { input.setText("") }
        view.findViewById<View>(R.id.btn_voice).setOnClickListener { startVoice() }
        view.findViewById<View>(R.id.btn_browse).setOnClickListener { hideKeyboard(); (activity as? MainActivity)?.openBrowse() }
        typeChips = view.findViewById(R.id.type_chips)

        home.trending.observe(viewLifecycleOwner) { if ((input.text?.trim()?.length ?: 0) < 2) showTrending() }
        home.load()
        renderRecent()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) { renderRecent(); if (input.text.isNullOrEmpty()) showKeyboard() } else hideKeyboard()
    }

    override fun scrollToTop(): Boolean { results.smoothScrollToPosition(0); input.requestFocus(); showKeyboard(); return true }

    fun startVoice() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say a movie, series or anime")
        runCatching { voice.launch(intent) }
            .onFailure { Toast.makeText(requireContext(), "Voice search isn't available", Toast.LENGTH_SHORT).show() }
    }

    private fun runSearch(q: String, debounce: Long) {
        searchJob?.cancel()
        if (q.length < 2) { showTrending(); return }
        cache[q.lowercase()]?.let { showCards("Results", it); return }
        searchJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(debounce)
            // Still typing: the last results stay, dimmed, instead of blinking away with every letter
            if (results.visibility == View.VISIBLE && title.text == "Results") results.alpha = 0.4f else showLoading()
            val found = repo.search(q)
            val cards = found.orEmpty()
            if (cards.isNotEmpty()) { cache[q.lowercase()] = cards; showCards("Results", cards); return@launch }
            val offline = requireContext().getSystemService(android.net.ConnectivityManager::class.java)?.let { cm ->
                cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) != true } == true
            if (offline || found == null) showState(R.drawable.ic_offline, if (offline) "You're offline" else "Couldn't search",
                if (offline) "Connect to the internet, then try again." else "Something went wrong on the way. Your search is still here.",
                "Try again") { runSearch(q, 0) }
            else showState(R.drawable.ic_search, "No results for “$q”", "Check the spelling, or browse by genre and year.", "Browse") {
                hideKeyboard(); (activity as? MainActivity)?.openBrowse()
            }
        }
    }

    private fun showTrending() {
        val trending = home.trending.value
        when {
            trending == null -> showLoading()
            trending.isEmpty() -> showState(R.drawable.ic_search, "Couldn't load trending", "You can still search by name.", "Try again") {
                showLoading(); home.refresh()
            }
            else -> showCards("Trending Now", trending)
        }
    }

    private fun showLoading() {
        skeleton.visibility = View.VISIBLE
        state.visibility = View.GONE; results.visibility = View.GONE; title.visibility = View.GONE; typeChips.visibility = View.GONE
    }

    private fun showState(icon: Int, heading: String, text: String, button: String, onClick: () -> Unit) {
        state.removeAllViews()
        state.addView(Parts.empty(requireContext(), icon, heading, text, button, onClick))
        state.visibility = View.VISIBLE
        skeleton.visibility = View.GONE; results.visibility = View.GONE; title.visibility = View.GONE; typeChips.visibility = View.GONE
    }

    private fun showCards(header: String, all: List<MediaCard>) {
        lastHeader = header; lastCards = all
        // Filter chips only for real results, and only when there's more than one kind to choose between
        val kinds = all.map { it.type }.distinct()
        val filterable = header == "Results" && kinds.size > 1
        if (typeFilter != null && typeFilter !in kinds) typeFilter = null
        renderTypeChips(if (filterable) kinds else emptyList())
        val cards = if (filterable && typeFilter != null) all.filter { it.type == typeFilter } else all
        title.text = header
        title.visibility = View.VISIBLE; results.visibility = View.VISIBLE; results.alpha = 1f
        skeleton.visibility = View.GONE; state.visibility = View.GONE
        results.adapter = MediaCardAdapter(cards, twoLines = header == "Results", typeFirst = header == "Results",
            onLongClick = { _, c -> QuickActions.show(requireContext(), c) },
            onClick = { _, c ->
                input.text?.toString()?.takeIf { it.isNotBlank() }?.let { LocalStore.addRecentSearch(it); renderRecent() }
                hideKeyboard()
                (activity as? MainActivity)?.openDetail(c)
            })
    }

    private fun renderTypeChips(kinds: List<com.anees.novamobile.data.model.MediaType>) {
        typeChips.removeAllViews()
        typeChips.visibility = if (kinds.isEmpty()) View.GONE else View.VISIBLE
        if (kinds.isEmpty()) return
        val dp = resources.displayMetrics.density
        val options = listOf<com.anees.novamobile.data.model.MediaType?>(null) + com.anees.novamobile.data.model.MediaType.values().filter { it in kinds }
        options.forEach { t ->
            typeChips.addView(TextView(requireContext()).apply {
                text = when (t) {
                    null -> "All"
                    com.anees.novamobile.data.model.MediaType.MOVIE -> "Movies"
                    com.anees.novamobile.data.model.MediaType.SERIES -> "Series"
                    com.anees.novamobile.data.model.MediaType.ANIME -> "Anime"
                }
                textSize = 13f; gravity = Gravity.CENTER
                setTextColor(0xE6FFFFFF.toInt())
                chipBackground(context.getDrawable(R.drawable.chip_bg)!!); isSelected = t == typeFilter
                setOnClickListener { com.anees.novamobile.ui.common.Ui.tick(it); typeFilter = t; showCards(lastHeader, lastCards) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (48 * dp).toInt()).apply { marginStart = (8 * dp).toInt() })
        }
    }

    private fun renderRecent() {
        if (!::recent.isInitialized) return
        recent.removeAllViews()
        showRecent()
        val dp = resources.displayMetrics.density
        LocalStore.recentSearches().forEach { q ->
            recent.addView(TextView(requireContext()).apply {
                text = q
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(0xE6FFFFFF.toInt())
                chipBackground(context.getDrawable(R.drawable.chip_bg)!!)
                setOnClickListener { input.setText(q); input.setSelection(q.length) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (48 * dp).toInt()).apply { marginStart = (8 * dp).toInt() })
        }
    }

    /** Only while the box is empty: over results they're noise. */
    private fun showRecent() {
        recentBox.visibility = if (input.text.isNullOrEmpty() && LocalStore.recentSearches().isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun imm() = requireContext().getSystemService(InputMethodManager::class.java)
    private fun showKeyboard() { input.requestFocus(); input.post { imm()?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) } }
    private fun hideKeyboard() { imm()?.hideSoftInputFromWindow(input.windowToken, 0) }

    companion object {
        private val cache = object : LinkedHashMap<String, List<MediaCard>>(32, 0.75f, true) {
            override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<MediaCard>>?) = size > 40
        }
    }
}
