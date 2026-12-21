Yªηx-®ιάjΧΆλiΊΪ+§j[h‘ιάΆινΫ―SΆΦ¥ΆλiΊΩbλ5package app.signalfinder.core

import kotlin.math.atan2
import kotlin.math.hypot

// Below this the back of the phone points almost straight up or down and heading is meaningless.
private const val MIN_HORIZONTAL = 0.3

/**
 * Direction the phone's back points, in degrees clockwise from the sensor fλΫh‘ιμ¶»§q«^t[™Ϋ\ΘΪ][Ϋ™HΩ\άΪ[Ϋ‹‚
‹Β™[XΪÒXY[™ΡYΚ›Ψ]\^JNέX›OΘΒ[X\έH\–Μ—KΡέX›J
B[›άH\–ΝWKΡέX›J
BY
\έ
X\έ›ά
HRS—ÒΤ’V“Σ•S
H™]\›[[YΘHX]ΡYά™Y\Κ][X\έ›ά
JB™]\›Y
YΘ
HYΘ
ΘΝ[ΩHYΒB