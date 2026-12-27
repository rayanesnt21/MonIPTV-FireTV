package com.rayane.moniptv

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Repo.init(this)
        if (Repo.account == null) showLogin() else showHome()
    }

    private fun showLogin() {
        setContentView(R.layout.activity_login)
        val name = findViewById<EditText>(R.id.name)
        val user = findViewById<EditText>(R.id.user)
        val pass = findViewById<EditText>(R.id.pass)
        val server = findViewById<EditText>(R.id.server)
        val connect = findViewById<Button>(R.id.connect)
        val error = findViewById<TextView>(R.id.error)
        name.requestFocus()

        connect.setOnClickListener {
            val a = Account(
                name = name.text.toString().trim().ifEmpty { "Mon IPTV" },
                server = server.text.toString().trim(),
                user = user.text.toString().trim(),
                pass = pass.text.toString()
            )
            if (a.server.isEmpty() || a.user.isEmpty() || a.pass.isEmpty()) {
                error.text = "Remplis l'identifiant, le mot de passe et le serveur."
                return@setOnClickListener
            }
            connect.isEnabled = false
            error.text = "Connexion…"
            lifecycleScope.launch {
                try {
                    Repo.check(a)
                    Repo.save(a)
                    showHome()
                } catch (e: Exception) {
                    error.text = e.message ?: "Erreur de connexion."
                    connect.isEnabled = true
                }
            }
        }
    }

    private fun showHome() {
        setContentView(R.layout.activity_home)
        val info = findViewById<TextView>(R.id.info)

        fun updateInfo() {
            val parts = ArrayList<String>()
            Repo.expiry?.let { parts.add("Expiration : $it") }
            parts.add("Playlist : ${Repo.account?.name ?: ""}")
            info.text = parts.joinToString("     ")
        }
        updateInfo()
        lifecycleScope.launch {
            try {
                Repo.account?.let { Repo.check(it) }
            } catch (e: Exception) {
                // pas grave : on garde l'accueil
            }
            updateInfo()
        }

        val tiles = mapOf(R.id.tileLive to Kind.LIVE, R.id.tileMovies to Kind.MOVIES, R.id.tileSeries to Kind.SERIES)
        for ((id, kind) in tiles) {
            val tile = findViewById<View>(id)
            tile.setOnClickListener {
                startActivity(Intent(this, BrowseActivity::class.java).putExtra("kind", kind.name))
            }
            tile.setOnFocusChangeListener { v, hasFocus ->
                val s = if (hasFocus) 1.05f else 1f
                v.animate().scaleX(s).scaleY(s).setDuration(120).start()
            }
        }
        findViewById<View>(R.id.tileLive).requestFocus()

        findViewById<Button>(R.id.refresh).setOnClickListener {
            Repo.items.clear()
            Repo.categories.clear()
            Toast.makeText(this, "Les listes seront rechargées", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.logout).setOnClickListener {
            Repo.logout()
            showLogin()
        }
    }
}
