package com.example.appsapp

import android.content.res.Resources
import android.os.Bundle
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar

class PolicyActivity : AppCompatActivity() {

    private var wrappedResources: Resources? = null

    override fun getResources(): Resources {
        val base = super.getResources()
        val current = wrappedResources
        if (current != null) return current
        return LocalTranslationManager.wrapResources(base).also { wrappedResources = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        LocalTranslationManager.installViewTranslationFactory(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_policy)

        val toolbar = findViewById<Toolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }

        val webView = findViewById<WebView>(R.id.webView)
        webView.loadUrl("file:///android_asset/policy.html")
    }
}