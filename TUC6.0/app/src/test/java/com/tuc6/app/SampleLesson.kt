package com.tuc6.app

/** Drawings as the AI is asked to make them ([com.tuc6.core.web.Draw]), for the tests and the preview pictures. */
object SampleLesson {
    private const val BACK = """<rect width="400" height="300" fill="#07121f"/>"""

    /** By number of the picture. */
    fun drawing(n: Int): String = "=== $n\n" + listOf(
        """<svg viewBox="0 0 400 300">$BACK
<circle cx="70" cy="60" r="28" fill="#ffb300"/><g stroke="#ffb300" stroke-width="4" stroke-linecap="round"><line x1="70" y1="14" x2="70" y2="4"/><line x1="112" y1="60" x2="124" y2="60"/><line x1="100" y1="90" x2="109" y2="99"/><line x1="40" y1="90" x2="31" y2="99"/></g>
<g stroke="#ffd36b" stroke-width="3" stroke-dasharray="8 7"><line x1="108" y1="82" x2="178" y2="140"/><line x1="98" y1="96" x2="160" y2="164"/></g>
<polygon points="150,150 330,130 360,220 165,245" fill="#143a52" stroke="#00e5ff" stroke-width="3"/>
<g stroke="#7fdfff" stroke-width="2"><line x1="195" y1="145" x2="214" y2="239"/><line x1="240" y1="140" x2="262" y2="233"/><line x1="285" y1="135" x2="310" y2="227"/><line x1="155" y1="182" x2="342" y2="160"/><line x1="160" y1="213" x2="351" y2="190"/></g>
<path d="M255 240 L255 285 M225 285 L285 285" stroke="#7fdfff" stroke-width="4" fill="none"/></svg>
mark 150 130 210 115 = Dito tumatama ang araw
mark 42 32 56 56 = Ang araw""",
        """<svg viewBox="0 0 400 300">$BACK
<rect x="30" y="100" width="90" height="70" rx="4" fill="#143a52" stroke="#00e5ff" stroke-width="3"/><g stroke="#7fdfff" stroke-width="2"><line x1="60" y1="100" x2="60" y2="170"/><line x1="90" y1="100" x2="90" y2="170"/><line x1="30" y1="135" x2="120" y2="135"/></g>
<path d="M120 135 L165 135 M245 135 L290 135" stroke="#ffb300" stroke-width="4" fill="none"/>
<rect x="165" y="95" width="80" height="85" rx="8" fill="#0d2436" stroke="#ffb300" stroke-width="3"/><path d="M180 137 q8 -22 16 0 q8 22 16 0" stroke="#ffb300" stroke-width="3" fill="none"/><circle cx="232" cy="110" r="4" fill="#7fffb0"/>
<path d="M290 140 L335 98 L380 140 L380 190 L290 190 Z" fill="#0d2436" stroke="#00e5ff" stroke-width="3"/><rect x="325" y="155" width="20" height="35" fill="#143a52" stroke="#7fdfff" stroke-width="2"/>
<text x="38" y="195" fill="#ffffff" font-size="15" font-family="sans-serif">Panel</text><text x="172" y="205" fill="#ffffff" font-size="15" font-family="sans-serif">Inverter</text><text x="315" y="212" fill="#ffffff" font-size="15" font-family="sans-serif">Bahay</text></svg>
mark 165 95 80 85 = Ginagawang kuryenteng pambahay""",
        """<svg viewBox="0 0 400 300">$BACK
<rect x="110" y="20" width="180" height="262" rx="18" fill="#0d2436" stroke="#7fdfff" stroke-width="3"/><text x="150" y="62" fill="#ffffff" font-size="17" font-family="sans-serif">Join Photos</text>
<rect x="130" y="85" width="140" height="36" rx="5" fill="#07121f" stroke="#7fdfff" stroke-width="2"/><text x="140" y="108" fill="#9fc4d0" font-size="14" font-family="sans-serif">Email</text>
<rect x="130" y="135" width="140" height="36" rx="5" fill="#07121f" stroke="#7fdfff" stroke-width="2"/><text x="140" y="158" fill="#9fc4d0" font-size="14" font-family="sans-serif">Password</text>
<rect x="130" y="205" width="140" height="42" rx="6" fill="#ffb300"/><text x="168" y="231" fill="#07121f" font-size="16" font-family="sans-serif">Continue</text></svg>
mark 130 205 140 42 = Dito pumindot
mark 130 85 140 36 = Ang email mo""",
    )[(n - 1) % 3] + "\n"
}
