// SPDX-License-Identifier: GPL-3.0-or-later
// 12-key ranking model. Training checkpoint SHA-256 fec1720314ed7731118fd9aa53c49bc2f580d70ab1fad63fa1a396aa9ea25fd5
// SHA-256 4d8c53a0f48d3dc8a91e4c783e473a28f1166cf40be33c1a4392252fe3712d5c
package dev.mozkey.bridge;

final class FlickRank32 {
    static final int BYTES=5644;
    static String[] chunks() {
        return new String[] {
                "RkxSMQAAACA+dAl2Ps6hsb7XRRs+M5K1vxwnQL3mWOI+6Y3cPoZdWT98uUo+oIkMPrIHuz4kHAU8VTPPPhZLvz7RaFM/UaAuPWn+mT60fpc+lBE4v3C0UT5X" +
                "nTa9vT10Pxzevr5q/H8+txsGviiJWj1ogtq+4qfnPvxM/j7ilsM+hlOuPpbnc73VPFG9mYdVvtvZXj6Aa9O/KhOdvOv0jj5ZvXi9KfZDPbT7az62qwk+Xszr" +
                "PiiRND1Da7A+9vP+vprQET5mrfc+pOGSPgWrpb4S19087mwKPhyMq70iXIu/LSdXPdNUMr6wC527RHK1vbetwL6m/IC+wEnTvtHB4T2Txwa9ghlOvcKvwr8p" +
                "XC89jGdFPnI8Gz5wHc0+nus9P0S1fD4feXA/JQyuvpbjub6622i+qaKzPjdesT7lUfu/OJ4bvmLdHj4qu1a+av9pPam1vL6c/IG9j0e6vto0wb4k+Zy+KvBi" +
                "vsK02jxds/S9owPnvdBwIz7Sfzy/HlKEP2SK376xPza+YCbIPblZZT1eS6Q+dJx6vwlOHT8n7iG+RUK1PkXO/j9I7G6/HTpqvZGj07zxwBk/BN80PiR74z0s" +
                "SFs9juCBvxrblj6nGuI+hmj1PobJAj3IzEQ729j0P0wju73sKJ09eFeevuvyyz4v9vI+D0bEvNBFQb0kz8Q+atscPhHCX7966IS+ENhwvnpFkL67eGu/Wuxi" +
                "voZHDj1aYOg77Dw1PtcIIj79lfq/THhkPqbkjr81nUc/jCcVPr5m5z83ONy/gLauPsXYcL7hnsk/Pne5O1IzBTxpssU+qPDkPl095j6jpHe+qmO+PbuEU7wC" +
                "ao++mT7xvcAN5j47Ljc77PP3vR4vbzzmNXe+4WIPP1n/oz2VE9g/UCsqPpCbQz4IP6W+rFvxvv4lsD4EV4i+wAKwvmkYAr4rruK+QjwBvgrjnj6qn3Y+yKXB" +
                "Po+CrD2bgZA+tN8SPQC66j4VwHA+RIfKPgsd2L2FwUA9rnFYvStReb5grOg/P1QNPbc28767mfO9gqn0v2Hy+T7UOhc+5VMmPuAYrb1BFri/Cor1PotdfD6M" +
                "AQw9dKqUPkEFwT4yUk4+SeIZvK5Aoz2XLg8+DysOv2ddVL62lPC+uynDPfzWF76RPYS9icdfvUd7xzvhBQ8/Jy+/PhiJqD4GVMg+yfd0vq9yLD4Xvh8+Xcvn" +
                "PsOBoz7Ns6y/I9MpPwwfm74S3gS9pbvavhP/hj4M2Ok+DCL/OPfF1L1UwU0+cEPcv/b73D5+O308dfEZPtKV2L4Zc3g/L95DvwxDd71ZHvq+nqokPwRdtzsK" +
                "fyA/wpS0vRIQX74eS6Y6oBsMvekILz35WjQ/H2mpvZSNN78hd4Y+KoebPoZ9WT0HpUQ+BMl1vcyp577difC91+JnP8ER9D6bmIk+3FNgvg4ZJj5taGy7NseZ" +
                "PsxItL0eeim+CZRSvcp81j2Ux/S8roaRvk3/4r4DtNa+GEaoO02+Wz1fG1U+HSdTvW5I4r011uK+Q9dUPdH1xrylYqe+JM6APY3kTTw2ivi9K8GKvcXzAj2Q" +
                "32c9iMjRvM7ZNr3nfL284cpovlPptD11BYo/k0CCPqZV+b2aQn4/B6AOvmTyaL6C+w49FX90PlEyzD0M2/e/QQOJvbBBdr8yMZO+fzG/vcKn07520EK9SAHv" +
                "vo2xI77M1A+/fm2xvsaVbb02g7A+gx8qu+hCDD5ZMhO+1hbqvpslTzysXDC+kBHxPySIvT8XgqO+tqRgPp0D2zsYcT292mrUPkikUz95/eq/Mvv0vWToLL6e" +
                "+Ac+jhGyPUfN1z6lqy0/A9FePd2BA74aBTk/EX5Hvza6Qz6iYZE+Z8aZvmIR5j4CZ0M+74X5Pu81Nj3Dxdw+jeAWvZXAdj3IwEC/GfIAvyj78j66neo+zUwr" +
                "PqljZj4UFKk/C7ujPrhunL6XiPg+vQFUvg4l+T6JE3g9oaLgPdG1S73hpyE/A56Gv1yAST2jUvE7xh/7Psz8gb2R0xI9yghSvwUKHj6OZVS+oM9yv6PMyL28" +
                "sCA+Jb+fPjn0Fb3Vcwe9jxDKPoqVZj+uUOK+h+E8vW1OFD4IUhi9mHEzvqS8mr82SGQ8bQUGvVFjp74mwEe+9YyBvxMUd72gyzm+g83xPpvunD3HIa0/CtjD" +
                "vohm1D439Jw+ceFBPkK5Bj2LbBy9r5fsPhUIKb2Cl6A+yoN3Prw+qD7HQMi+mGa5PoK43D7beX2+edkyvsdMDz3/c8+/AW6rP3ZlZj2lwGm+PQ75v4+K9T0I" +
                "vJW+BRJyPdeR3T4thbI9v/f1vwEpPb5bO44+VeU7Pp9mtz5aNH0+04GDPPoS+j1zacA9bFwdPwWoAD8Bbt4+nD0RPjMAXD6QAlA9vRKfvx/XQr5PIaA+DNY9" +
                "vkLtm74e20w9kfJGvzdsZr20aD++ifD+PssiNz6YqAY+7uB3vx7eu70Xm/+9d+f5PuWTLD4b6pO/Le5wPwxvDz7aZdc+jkjKPoHEmD8n5Mg+vTFhPssWYb3h" +
                "tuA/EAvmPoJ1u70z13Y+fnEpvmTQY74AJRU+Yop1v5PRqDtXg5S9BGfCvmVRCD6LS2E/CxpRP0da5r1tqTu/HB6rvURaezoUPyo9ToQdPitKML8dp988/2sG" +
                "PjT2L74a2Cm++81lvp5T3r893M89v7R5PnvVsj4ThnY+GBKKPvwDZ73+Zow/LytVvrMr6r5DYDG981tyPQ/bZL6jJvu9d9+uPeCAyzxXIRa9lBu8vjsFRrzx" +
                "m708mWmovVjjSL3yYcu+AdEfvjym0r4w+iK96GEivHjUcDwPe+y9omPsPLxL8j3asWQ9EtrzvhYo2L1ji389aSbZPhTLUr4NJDw+E46hu4EuNr4wt+I9aZ2K" +
                "ve2yzz1vtmU/CXEHvuskVj4leUi+tRgwvd7JWD74B+Y+oCuzPx01Tr2xdCm/FJvRPtrfQj7ZVVA9ePOvvHuvNr6HN+0+lP63vk3DQz7ixCi8GjypPupSZrz+" +
                "03q9b2EAvrHQqz4QBOE9jaC5vh1hYL0ILeu+rYRBvaCF9j70xvc+uSu8vjKv/r2yG/O+J9BiPg1CSL+1GTo+ID3nPIVZHL8nzK8+OIEVPmHzAD6oMf092iL5" +
                "PwZrzz5GCRk+wLFTPjIww72vGEo+mHYwvlmIUD5s6cu+dZ2xvyoIm73zcMW/RNVuPxRnUD7I3gw/hylSPsnMIb0xiCO9U5oMvwklwr6SzFu/BCpRvgY4uj7Q" +
                "6LG94L/xvaaemD8nGJ4+IcNoPvel7j5MJZo/G7F4ugsKlD4FSqy9ZKbLvjr/472ncR47uCS/vRX68j5bIQe+90DHvlleoD3feLi8sUpUPzJq1b6PkSm+iQqO" +
                "vgPv9r16ZFe9fOyJvpOS9b87zYy9inT0PmRKXL6VEJC+LGWfPdDxwzqVJaU+fGXGv6TThz8UYRO+7swXPgZCnj6BEcU/jDPwPuoLsb3a8uS+FsazPPhQk724" +
                "k+u9jRFGvc18Lr0f6PU+D2CGPSMJqT32gJi94Wauvih5B70/3cw9FfTZPgrit72w9x8+ActfvawsRr5V//09nW9qvhkSDj3ge4E9JW6qPhkphL3/dDK7clMc" +
                "vjr7nb4WF+O+yu9HPprGAr4N4Go/GyyAPtOy+L6jWjY7lZJ3vTNaiL6UKmS/JJeEvpVmcL0Rz/a9EuKoPiM4Sz6cVVg+j2abO+P0JT5RMjA+vGaqvnH6Ez4v" +
                "pcE9nScAvh4U8j0mAAE9qC6gPaWwBT4J96y9juLbvomo1ryJ3hm87V4uPjoclDzvg6e9xhZoPdynfr6sq3u+eu0Hvifeuz9PhrW+hbafP6G5qb6sWwu+y2+U" +
                "vRKW8r50TCk92ix+um8Kjj4+7ls+kFIoPgT3jD5mP5E/J7qrPy8KWr4qMEQ9Zl/iPSIr8T8/sjy+k3TQPtmohj5sFeI+k2GXPeyvbD7HrA8+Doc2PjQSSD4+" +
                "RYg+PdjWvEiYpz4Cvws+T758vhaejz03Sra992gZPlFdST2+3l6+ofFCvoARWzySsTc+WMs6vji35j0rP62+xG32PuY0XLwMOqw8CpSqPqhQsz0sZcy9qcf4" +
                "vq9KJL5XhoC/Caf5vjNIU720+4U8r4avPgTNuz35WCg+bCr+PqAfir04UiQ+6x6QvqW0Oz6lgFc+sicYvohr7z4pHXy+7qZFPRSKNLzDUWc8g883P4G3nzzn" +
                "s5Q+IVHzPRkopb8ZI/U/INg6Pymksb8p5pi9rUF4vY+mWb27Ooc9zp42PiGME76FyZ2+M6LAvgpOq77NpNc+zIq+Pz5cbb3kG4e+MW/0Pp0ZtD5nUhm+bLwW" +
                "vnXQFLxXUIk+poarPuG/XT7Xw/4/EmDtvovxlD0jeM+9M8X+Pu4daz6sF+S+pO0bvseJQD9Fecw+QXgjP1+1J76E6Am/JnoLPZWnyb39uW++4yxMvy7QsD30" +
                "z88+EInNPzNaCj0Qbvy+4eg9vkjwFD4DDkw8ud/dPecBrz9BU3U9om5nPLLQvj0RU8Y+7d2NvMPK/D9TGMO9BjAKPn/1Kz5wTdC93mPcPPC3BD669fU+JkXW" +
                "vh0CHz4FR3+9ISvXPwpSCD1pbni+BtlKPbqpyb5G3JY+xQehvqyItD6DLK8+vG2SPtJqeT6utqO/V2kdPxWJjD7oywQ+1csxvTS3qD6VqHc+GlKzvvlwW72B" +
                "bnm/kGy5PuCcaz6z+KI/PqL5PiScOD4hKGQ/An1LvxX/AT4Xrre+SccPvrcuwL2VIX6/bkrvPaRze7z6Y9k+5vpYPKZuaD49wsY/E3EdPvCT0rxoUBW9tzHR" +
                "Ohc/Iz6GGLg/Fv4Hvsqnrb8TKbe+R7sSvXQPR77hNuG+jsQbPxf5ST3NtUm+tn3qPizbp78F6tm/iqDnvd7GMb5NbGY+ADGOPwsS6b3uEOI9zf01PvbAxD72" +
                "iWI/OerKvhuEpD2rgt6+alyZPliVOr0bUBu+2NLXvtSPfD6bU2O+Jo1kviGklry/GvA9i6QrPXHleLwD8VC+QDPxvb/RxL4gx528h8+3PEaCzz00a5w9EOas" +
                "vknvmL24UBw8KGoQvhp5gr420569+kNdPCjI7L2f7Iu8hsRHvWcYhb3CwZi72uGrPZogWL33x4C+McWqvfm2b73gjfi7hKdePblc27382fy+6Itdvou0uz5X" +
                "PKo/QmTAvwtpzb8VBdc+0Eq2Pg1KJzxHO829P8EqviXiyr3L0dy+eMGSPvSm176u90a/tBTnPoZzWb7UmQg+K0KGPtehUz3+DLE/AntJPtvWiz4SPBA+8d3+" +
                "PYSZdj5ibQK/J8L0Pdmo4D7KtwK/E8Oqv52nCj48jom9n13jvp884L2Z6Ka+cxXWPYEH2L2fbbi+gA4FviX6nD3Xalm+e9EuvjtSTLttFoq+WB/uvVbslj26" +
                "x0y+Gj+gPZQOJ71gyXO9e6Z/vmyEbr1srWs8+KKsPOz0PL3lYjo+aK4UvhICBr6FMGi9ijo/vhKQN73eCjq+saCiviSC171UunK+Zn9OvOhtxz6qAyQ/BCaj" +
                "vxhzgb8PjWO+bTmJPiFJh76rxYm+sqBsPwR6zDz1TB++KQTJPfcXYr7oe6O/ge3XvmoxMj0ZN+0+Mb2KPwNZ0T2xgrG+QiejPsRRUz6rwpg/FHBXuYPc8D5x" +
                "vc2+s4FoPpLiPj4vsrS+oRSuvkOt+D7OLxW9SWQZvhFllr3rtIu9t4YDvmPyW74ECBK+TjL7vjliQb5I1AQ9BFLKPaSwML3MwEi+gjPavpYZib6ese89WUyq" +
                "vqQHKr6gcdO94a7bPE+P7D04iIS8UDbevoAZeb2qVCK9fffCPd0y3D1GwZG9y1kvvniGTL1JU2q+FKLqvZ5o0TzNvK2+bRi7vUXvsj1FzOA+B/Z4PRTryDwa" +
                "ElK99DvTvAPocbyEjLy8xwmPvWZeRD4LBTW+MyFhvb1Jzr4wYQ88pqBIvdEq7j0x93i+QSkdvg3lY74r1Zk9ElQZPVuB+r5CbcA9jUZ2PTr4nj0DM5q9D6cA" +
                "vh0k2b57d2S9jqhLPJKJxb25c+A+jzrOPhxkTD4JYqe/EXhdPwWVuj8VZRM/DfLmPipvnD4sQzs92q/cvozaUb4Q5LW/f8XKPs0ZlT6okgg/SbtgPiUFsj3l" +
                "p0k+hIP4vwvqo73KYsc9NmimvnsZ/b5PCV6/ajC4PVeosD43G7g+/JQIPk8i6T2gjyM/CbhvPoxq4D5DH2c+QPEoPqeiJT4L4Xe/SOHlPwlL6z8G0Qw+yJ1c" +
                "venMLj7Hc7E9+6QnvqnXwD4WcDi/kN4wPphJCz8Sc10/EI9rPlWbez5z6D4+9y6Kvpkw870Bs7m9iQEVvuPTmb3s20G/U9ntPSvbKz4oGQA/GB0MPo7Gxz6W" +
                "Aqw/DThWPsj2PT5cneg+3ZnVPZuGuD6G17e/NlPwPuqZCj7koRA+iQvAvOga6T6QKrw9/XIxvkj4db0TODm/ooKsPmZn0z8Ssvk/M9lxPV57EL0nA+4+qZGZ" +
                "vxMlAj2hyDQ+FEFyviivzr5B1q+/IjijveHppD3MMIU/KITYPo63Vj1u1i8+y2Z5PwoXYj36Joa9GJJRvuArDj6s4oQ/FcQ7vyqKS7/Pgy4/Ju3IPh8L1b/O" +
                "65C/ZJs3Pd1JTzx8jiS/ExDIPwtXgr7SIS499La8vp1b8r62g6Y+vcdUPuXpHDv5iAi+r1TNvXttDz6V6nY/IK8jvaNC3j6q/cw9GKlBPrFRGT6xCn6+gMmU" +
                "voRmsT4RCbW+8jmdPbqmbj5ZunA/Slu2vzB8EL9ZAKW+43QmPxpel78WvMe/jQ6bPloISj1DQKs+yKezPgu8ub+RAEQ/BKBjv5vMNb8kQxo+N0ZLP6Npqj2d" +
                "RMC/m8cMPg6fvT7aI+M/L1GXvR2mFz4pFN0++EhgvrO7bz601a27EXK6vgqVjL8USLo8H7dHvaMAgT2zCK8/JuT4vyg24r7r3w69yPWWPjcMnb7ikVS+sbVg" +
                "PraoBD29/I+9yHn6Phd7zL7xKii/QFUxvmyUoL29lus+h4YqPwns/D4OWso9Ah0QPjwkgD8Krrg/BSsDvT5hnj4GFJq+0bP3PonQVj6LsUO+3PO6vusAbT2p" +
                "Usu9K211vjtt3Ly6UaU93jZrPY+3Vb2rWoG+IRv1vlmiEb1eD8a9A8mDvho6GL4ZxSE9cYdkvkO08D2qcqK+HswNPNdeRr4GM6O98sEZPW8pGz4AyxC8+vp8" +
                "vUdvPz2BXNs9CztjPgyxor4QMai9FLKBvK5v5j2ROUe9FTouvkOcMr2bt1C+/Yr2Pz1w0z7KjN4+of1Gv/7drL5FaYW+dK6FPvRmer6Cm7c+788PPuIZx735" +
                "aem+z6OtPqJf0b1kocG+yF2Yvo2E2T3qZ/U8B2p8PvzdpzzdsBq+ky3xPauT0T78K10+i2HPvYM95D5a9Am/ox6+PQcn6jwYfzS+cWS2vzAt0D7U/3c8nyat" +
                "vw68iz6KmEW9d0pVPuPZiDsw+g4+97TrvcWjTT0YNZi+6k7MvxUvo78IaVc/SAfeP0orWD6HOJ49sTyqP0qqrw=="
        };
    }
}
