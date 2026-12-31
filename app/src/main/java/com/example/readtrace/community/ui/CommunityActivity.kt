package com.example.readtrace.community.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.readtrace.R
import com.example.readtrace.util.FloatingBack

/**
 * 阅痕云端展览广场独立入口 Activity，内部直接托管 [CommunityFragment]，
 * 避免与底部导航栏「广场」Tab 维护两套重复界面逻辑。
 */
class CommunityActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_community_host)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.communityActivityContainer)) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(
                    R.id.communityActivityContainer,
                    CommunityFragment.newInstance(showBackInset = true),
                    TAG_COMMUNITY_FRAGMENT,
                )
                .commitNow()
        }

        FloatingBack.install(this, lightInDayMode = true)
    }

    companion object {
        private const val TAG_COMMUNITY_FRAGMENT = "tag_community_fragment"

        fun createIntent(context: Context): Intent = Intent(context, CommunityActivity::class.java)
    }
}
