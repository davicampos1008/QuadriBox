package com.example.data.repository

import com.example.data.archive.SmartFolderMatcher

/**
 * Built-in catalog of authentic chronological reading trails for iconic Marvel, DC, Vertigo,
 * and Image comic campaigns. Always available in 0ms (even completely offline) and matched
 * automatically against the user's own Drive/offline shelf.
 */
object CuratedReadingTrails {

    private data class CuratedEntry(
        val aliases: List<String>,
        val trail: DiscoveredReadingTrail
    )

    private fun step(
        index: Int,
        phase: String,
        title: String,
        notes: String,
        year: String,
        searchQuery: String = title
    ) = DiscoveredTrailStep(
        orderIndex = index,
        phaseLabel = phase,
        issueTitle = title,
        notes = notes,
        year = year,
        coverUrl = null,
        searchQuery = searchQuery
    )

    private val entries: List<CuratedEntry> = listOf(
        CuratedEntry(
            aliases = listOf("guerras secretas", "secret wars", "guerras secretas 2015", "secret wars marvel"),
            trail = DiscoveredReadingTrail(
                title = "Guerras Secretas (2015)",
                universeOrPublisher = "Marvel Comics",
                summary = "O colapso final do Multiverso Marvel nas incursões de Jonathan Hickman: os restos de todas as realidades formam o Mundo Bélico sob o domínio do Deus Imperador Destino.",
                coverUrl = null,
                sourceQuery = "Guerras Secretas Marvel",
                steps = listOf(
                    step(0, "1. Prólogo", "Novos Vingadores #1–6 (Tudo Morre)", "Os Illuminati descobrem as incursões entre universos paralelos", "2013", "New Avengers Everything Dies"),
                    step(1, "1. Prólogo", "Vingadores: O Tempo se Esgota (Time Runs Out)", "Contagem regressiva final de 8 meses até a colisão da Terra-616 e Terra-1610", "2014", "Avengers Time Runs Out"),
                    step(2, "2. Principal", "Guerras Secretas #0–1 (O Fim do Multiverso)", "A incursão final destrói os universos clássico e Ultimate", "2015", "Secret Wars 2015 #1"),
                    step(3, "2. Principal", "Guerras Secretas #2 (Bem-vindo ao Mundo Bélico)", "A apresentação do império de Destino e da Tropa Thor", "2015", "Secret Wars 2015 #2"),
                    step(4, "2. Principal", "Guerras Secretas #3–4 (Sobreviventes das Balsas)", "Heróis e vilões do antigo universo despertam no Mundo Bélico", "2015", "Secret Wars 2015 #3"),
                    step(5, "3. Tie-in", "Cerco / Thors / Velho Logan (Battleworld)", "Histórias essenciais dos domínios do Mundo Bélico", "2015", "Old Man Logan Secret Wars"),
                    step(6, "2. Principal", "Guerras Secretas #5–6 (A Rebelião)", "Os sobreviventes descobrem a verdade sobre o poder de Destino", "2015", "Secret Wars 2015 #5"),
                    step(7, "2. Principal", "Guerras Secretas #7–8 (Batalha pelo Castelo)", "Pantera Negra, Namor e os rebeldes avançam contra Destino", "2015", "Secret Wars 2015 #7"),
                    step(8, "4. Epílogo", "Guerras Secretas #9 (Além)", "O confronto final entre Reed Richards e Victor von Doom recria o Multiverso", "2016", "Secret Wars 2015 #9")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("guerra civil", "civil war", "guerra civil marvel", "civil war marvel"),
            trail = DiscoveredReadingTrail(
                title = "Guerra Civil",
                universeOrPublisher = "Marvel Comics",
                summary = "Após a tragédia em Stamford, a Lei de Registro de Super-Humanos divide os heróis da Marvel entre o lado do Homem de Ferro e a resistência liderada pelo Capitão América.",
                coverUrl = null,
                sourceQuery = "Guerra Civil Marvel",
                steps = listOf(
                    step(0, "1. Prólogo", "Estrada para a Guerra Civil (Road to Civil War)", "Homem-Aranha, Quarteto Fantástico e Illuminati preparam o terreno do conflito", "2006", "Road to Civil War"),
                    step(1, "2. Principal", "Guerra Civil #1", "Tragédia em Stamford e anúncio da Lei de Registro", "2006", "Civil War #1"),
                    step(2, "2. Principal", "Guerra Civil #2", "Homem-Aranha toma uma decisão histórica diante das câmeras", "2006", "Civil War #2"),
                    step(3, "3. Tie-in", "Homem-Aranha: Guerra Civil (#532–538)", "As consequências diretas da revelação de Peter Parker", "2006", "Amazing Spider-Man Civil War"),
                    step(4, "2. Principal", "Guerra Civil #3–4", "O primeiro grande choque entre os dois lados e a chegada de um clone inesperado", "2006", "Civil War #3"),
                    step(5, "3. Tie-in", "Linha de Frente (Civil War: Front Line)", "A cobertura jornalística e os bastidores da guerra civil", "2006", "Civil War Front Line"),
                    step(6, "2. Principal", "Guerra Civil #5–6", "A prisão da Zona Negativa e a virada de lado de heróis-chave", "2006", "Civil War #5"),
                    step(7, "2. Principal", "Guerra Civil #7 (Batalha Final)", "O confronto derradeiro nas ruas de Nova York", "2007", "Civil War #7"),
                    step(8, "4. Epílogo", "Guerra Civil: A Confissão & A Morte do Capitão América", "As consequências trágicas para Tony Stark e Steve Rogers", "2007", "Civil War The Confession")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("desafio infinito", "infinity gauntlet", "manopla do infinito", "guerra infinita", "thanos"),
            trail = DiscoveredReadingTrail(
                title = "Desafio Infinito",
                universeOrPublisher = "Marvel Comics",
                summary = "Thanos reúne todas as seis Joias do Infinito para cortejar a Morte, obrigando Adam Warlock e os heróis remanescentes da Terra a enfrentarem um deus supremo.",
                coverUrl = null,
                sourceQuery = "Desafio Infinito Marvel",
                steps = listOf(
                    step(0, "1. Prólogo", "Surfista Prateado #34–38 (O Retorno de Thanos)", "Thanos ressuscita e começa a planejar sua ascensão", "1990", "Silver Surfer Rebirth of Thanos"),
                    step(1, "1. Prólogo", "Thanos em Busca do Poder #1–2 (Thanos Quest)", "Thanos derrota os Anciões do Universo e conquista cada uma das seis Joias", "1990", "Thanos Quest"),
                    step(2, "2. Principal", "Desafio Infinito #1 (Um Deus Entre Nós)", "O estalar de dedos que apaga metade de toda a vida no universo", "1991", "Infinity Gauntlet #1"),
                    step(3, "2. Principal", "Desafio Infinito #2–3", "Adam Warlock reúne os heróis sobreviventes e monta o contra-ataque", "1991", "Infinity Gauntlet #2"),
                    step(4, "2. Principal", "Desafio Infinito #4 (Batalha no Espaço)", "Os heróis da Terra enfrentam Thanos frente a frente", "1991", "Infinity Gauntlet #4"),
                    step(5, "2. Principal", "Desafio Infinito #5 (As Entidades Cósmicas)", "Galactus, Eternidade e os Celestiais entram na guerra", "1991", "Infinity Gauntlet #5"),
                    step(6, "4. Epílogo", "Desafio Infinito #6 (O Destino da Manopla)", "Nebulosa, Warlock e o novo guardião das Joias do Infinito", "1991", "Infinity Gauntlet #6"),
                    step(7, "4. Epílogo", "Guerra Infinita #1–6 (Continuação)", "O Magus retorna como a próxima grande ameaça cósmica", "1992", "Infinity War #1")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("dinastia m", "house of m", "feiticeira escarlate", "dizimacao"),
            trail = DiscoveredReadingTrail(
                title = "Dinastia M",
                universeOrPublisher = "Marvel Comics",
                summary = "Com a mente fragmentada, Wanda Maximoff altera toda a realidade para um mundo governado pelos mutantes e pela Casa de Magnus — até que Wolverine desperta suas memórias.",
                coverUrl = null,
                sourceQuery = "Dinastia M Marvel",
                steps = listOf(
                    step(0, "1. Prólogo", "Vingadores: A Queda (Avengers Disassembled)", "O colapso psicológico de Wanda que destrói a Mansão dos Vingadores", "2004", "Avengers Disassembled"),
                    step(1, "1. Prólogo", "Excalibur #11–14 (Genosha)", "Professor Xavier e Magneto tentam curar a Feiticeira Escarlate", "2005", "Excalibur Genosha"),
                    step(2, "2. Principal", "Dinastia M #1–2", "Os Vingadores e X-Men debatem o destino de Wanda e acordam em um novo mundo", "2005", "House of M #1"),
                    step(3, "2. Principal", "Dinastia M #3–4", "Wolverine e Layla Miller despertam os heróis para a realidade original", "2005", "House of M #3"),
                    step(4, "3. Tie-in", "Wolverine / Homem-Aranha: Dinastia M", "As vidas perfeitas que cada herói precisa sacrificar", "2005", "Spider-Man House of M"),
                    step(5, "2. Principal", "Dinastia M #5–7", "A invasão a Genosha e o confronto final contra Magneto", "2005", "House of M #5"),
                    step(6, "4. Epílogo", "Dinastia M #8 & Dizimação (Dia M)", "As três palavras que mudaram o universo mutante para sempre", "2005", "House of M #8")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("planeta hulk", "planet hulk", "hulk contra o mundo", "world war hulk"),
            trail = DiscoveredReadingTrail(
                title = "Planeta Hulk & Hulk Contra o Mundo",
                universeOrPublisher = "Marvel Comics",
                summary = "Exilado pelos Illuminati no planeta selvagem Sakaar, o Hulk passa de gladiador a imperador — até uma tragédia trazê-lo de volta à Terra em busca de vingança implacável.",
                coverUrl = null,
                sourceQuery = "Planeta Hulk Marvel",
                steps = listOf(
                    step(0, "1. Prólogo", "Novos Vingadores: Illuminati (Exílio)", "Homem de Ferro, Reed Richards, Estranho e Raio Negro decidem exilar o Hulk", "2006", "New Avengers Illuminati"),
                    step(1, "2. Principal", "Planeta Hulk: Exílio (Incredible Hulk #92–95)", "A chegada em Sakaar e o início na arena de gladiadores", "2006", "Planet Hulk #92"),
                    step(2, "2. Principal", "Planeta Hulk: Anarquia (#96–99)", "O Pacto de Guerra se une e a rebelião contra o Rei Vermelho cresce", "2006", "Planet Hulk #96"),
                    step(3, "2. Principal", "Planeta Hulk: Aliança & Armagedom (#100–105)", "A conquista de Sakaar e a tragédia que acende a fúria do Cicatriz Verde", "2007", "Planet Hulk #100"),
                    step(4, "2. Principal", "Hulk Contra o Mundo: Prólogo & #1–2", "O Hulk retorna à Lua e exige os Illuminati em Manhattan", "2007", "World War Hulk #1"),
                    step(5, "2. Principal", "Hulk Contra o Mundo #3–4", "Doutor Estranho, Quarteto Fantástico e X-Men tentam conter o Hulk", "2007", "World War Hulk #3"),
                    step(6, "4. Epílogo", "Hulk Contra o Mundo #5 (O Confronto com o Sentinela)", "A batalha mais destrutiva da Terra e a revelação sobre Sakaar", "2007", "World War Hulk #5")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("invasao secreta", "invasão secreta", "secret invasion", "skrulls"),
            trail = DiscoveredReadingTrail(
                title = "Invasão Secreta",
                universeOrPublisher = "Marvel Comics",
                summary = "Durante anos, os Skrulls se infiltraram silenciosamente entre os maiores heróis e organizações da Terra. Agora a invasão começa — e não se pode confiar em ninguém.",
                coverUrl = null,
                sourceQuery = "Invasão Secreta Marvel",
                steps = listOf(
                    step(0, "1. Prólogo", "Novos Vingadores: A Revolução (#27–31)", "A descoberta chocante da primeira infiltrada Skrull", "2007", "New Avengers Secret Invasion"),
                    step(1, "1. Prólogo", "Invasão Secreta: Prólogo (A Infiltração)", "Os sinais da conspiração em S.H.I.E.L.D. e nos Vingadores", "2008", "Secret Invasion The Infiltration"),
                    step(2, "2. Principal", "Invasão Secreta #1–3", "Uma nave cai na Terra Selvagem trazendo heróis que afirmam ser os verdadeiros", "2008", "Secret Invasion #1"),
                    step(3, "2. Principal", "Invasão Secreta #4–6", "A invasão total de Nova York e a contra-ofensiva liderada por Nick Fury", "2008", "Secret Invasion #4"),
                    step(4, "2. Principal", "Invasão Secreta #7–8", "A batalha final no Central Park contra a Rainha Veranke", "2008", "Secret Invasion #7"),
                    step(5, "4. Epílogo", "Reinado Sombrio (Dark Reign)", "Norman Osborn assume o controle da segurança global", "2009", "Dark Reign Marvel")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("aniquilacao", "aniquilação", "annihilation", "annihilation marvel"),
            trail = DiscoveredReadingTrail(
                title = "Aniquilação (Saga Cósmica)",
                universeOrPublisher = "Marvel Comics",
                summary = "A Onda de Aniquilação sai da Zona Negativa liderada pelo Aniquilador e destrói o Império Kree e Xandar, forçando Nova, Surfista Prateado, Ronan e Super-Skrull a se unirem.",
                coverUrl = null,
                sourceQuery = "Aniquilação Marvel",
                steps = listOf(
                    step(0, "1. Prólogo", "Drax, o Destruidor #1–4 & Aniquilação: Prólogo", "A queda da Tropa Nova e o surgimento da Onda de Aniquilação", "2006", "Annihilation Prologue"),
                    step(1, "3. Tie-in", "Aniquilação: Nova #1–4", "Richard Rider se torna o último Centurião Nova", "2006", "Annihilation Nova"),
                    step(2, "3. Tie-in", "Aniquilação: Surfista Prateado / Ronan / Super-Skrull", "Os arautos de Galactus e o Império Kree resistem à invasão", "2006", "Annihilation Silver Surfer"),
                    step(3, "2. Principal", "Aniquilação #1–3", "A Frente Unida se organiza sob o comando de Nova e Senhor das Estrelas", "2006", "Annihilation #1"),
                    step(4, "2. Principal", "Aniquilação #4–6", "Thanos, Galactus e a batalha decisiva pelo destino do cosmos", "2007", "Annihilation #4"),
                    step(5, "4. Epílogo", "Aniquilação: A Conquista (Guardiões da Galáxia)", "O nascimento da equipe moderna dos Guardiões da Galáxia", "2007", "Annihilation Conquest")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("vingadores vs x-men", "avengers vs x-men", "avx", "vingadores x-men"),
            trail = DiscoveredReadingTrail(
                title = "Vingadores vs. X-Men",
                universeOrPublisher = "Marvel Comics",
                summary = "A Força Fênix retorna à Terra mirando Esperança Summers. Ciclope acredita que ela salvará os mutantes; os Vingadores temem a destruição do planeta.",
                coverUrl = null,
                sourceQuery = "Vingadores vs X-Men",
                steps = listOf(
                    step(0, "1. Prólogo", "Vingadores: A Cruzada das Crianças & AvX #0", "O retorno da Feiticeira Escarlate e o prenúncio da Fênix", "2012", "Avengers vs X-Men #0"),
                    step(1, "2. Principal", "Vingadores vs. X-Men #1–4", "O desembarque em Utopia e a batalha na Lua", "2012", "Avengers vs X-Men #1"),
                    step(2, "2. Principal", "Vingadores vs. X-Men #5–8 (O Quinteto Fênix)", "Cinco mutantes absorvem o poder da Fênix e remodelam o mundo", "2012", "Avengers vs X-Men #5"),
                    step(3, "2. Principal", "Vingadores vs. X-Men #9–12", "K'un-Lun, Fênix Negra e a batalha final pelo futuro mutante", "2012", "Avengers vs X-Men #9"),
                    step(4, "4. Epílogo", "AvX: Consequências #1–5", "O destino de Ciclope e o início da era Nova Marvel", "2012", "AvX Consequences")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("aranhaverso", "spider-verse", "spider verse", "universo aranha", "homem aranha"),
            trail = DiscoveredReadingTrail(
                title = "Aranhaverso (Spider-Verse)",
                universeOrPublisher = "Marvel Comics",
                summary = "Morlun e os Herdeiros caçam totens-aranha por todo o Multiverso, reunindo Peter Parker, Miles Morales, Spider-Gwen e o Homem-Aranha Superior em uma aliança épica.",
                coverUrl = null,
                sourceQuery = "Aranhaverso Marvel",
                steps = listOf(
                    step(0, "1. Prólogo", "No Limite do Aranhaverso #1–5 (Edge of Spider-Verse)", "A estreia da Spider-Gwen, Homem-Aranha Noir e SP//dr", "2014", "Edge of Spider-Verse"),
                    step(1, "2. Principal", "O Espetacular Homem-Aranha #9–11 (Aranhaverso Parte 1–3)", "O exército de Aranhas se reúne na Zona Segura", "2014", "Amazing Spider-Man Spider-Verse #9"),
                    step(2, "3. Tie-in", "Aranhaverso: Equipes & Mulher-Aranha", "Missões paralelas em dimensões alternativas", "2014", "Spider-Verse Team-Up"),
                    step(3, "2. Principal", "O Espetacular Homem-Aranha #12–14 (Batalha no Mundo-Teia)", "O confronto definitivo contra Solus e os Herdeiros", "2015", "Amazing Spider-Man Spider-Verse #12"),
                    step(4, "4. Epílogo", "O Espetacular Homem-Aranha #15", "O retorno de cada Aranha ao seu universo e os Guerreiros da Teia", "2015", "Amazing Spider-Man #15")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("fenix negra", "fênix negra", "dark phoenix", "saga da fenix", "x-men fenix"),
            trail = DiscoveredReadingTrail(
                title = "X-Men: A Saga da Fênix Negra",
                universeOrPublisher = "Marvel Comics",
                summary = "O clássico definitivo de Chris Claremont e John Byrne: manipulada pelo Clube do Inferno, Jean Grey perde o controle sobre o poder cósmico da Fênix.",
                coverUrl = null,
                sourceQuery = "Saga da Fênix Negra X-Men",
                steps = listOf(
                    step(0, "1. Prólogo", "Uncanny X-Men #129–131 (O Clube do Inferno)", "A apresentação de Kitty Pryde, Emma Frost e o Clube do Inferno", "1980", "Uncanny X-Men #129"),
                    step(1, "2. Principal", "Uncanny X-Men #132–134 (A Rainha Negra)", "Wolverine enfrenta os soldados do Clube e a Fênix Negra desperta", "1980", "Uncanny X-Men #132"),
                    step(2, "2. Principal", "Uncanny X-Men #135–136 (O Consumo de uma Estrela)", "A Fênix Negra devora um sistema estelar e os X-Men tentam salvar Jean", "1980", "Uncanny X-Men #135"),
                    step(3, "4. Epílogo", "Uncanny X-Men #137–138 (O Julgamento na Lua)", "Os X-Men contra a Guarda Imperial Shi'ar pelo destino de Jean Grey", "1980", "Uncanny X-Men #137")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("crise nas infinitas terras", "crisis on infinite earths", "crise dc"),
            trail = DiscoveredReadingTrail(
                title = "Crise nas Infinitas Terras",
                universeOrPublisher = "DC Comics",
                summary = "A megassaga que redefiniu os quadrinhos de super-heróis: o Antimonitor destrói universos inteiros com uma onda de antimatéria, unindo heróis e vilões de todas as Terras.",
                coverUrl = null,
                sourceQuery = "Crise nas Infinitas Terras DC",
                steps = listOf(
                    step(0, "2. Principal", "Crise nas Infinitas Terras #1–3", "O Monitor recruta campeões enquanto a Terra-3 cai diante da antimatéria", "1985", "Crisis on Infinite Earths #1"),
                    step(1, "2. Principal", "Crise nas Infinitas Terras #4–6", "A origem do Monitor e as últimas cinco Terras sobreviventes", "1985", "Crisis on Infinite Earths #4"),
                    step(2, "2. Principal", "Crise nas Infinitas Terras #7–8", "Os sacrifícios inesquecíveis da Supergirl e de Barry Allen (Flash)", "1985", "Crisis on Infinite Earths #7"),
                    step(3, "2. Principal", "Crise nas Infinitas Terras #9–10", "A batalha na Aurora dos Tempos contra o Antimonitor", "1986", "Crisis on Infinite Earths #9"),
                    step(4, "4. Epílogo", "Crise nas Infinitas Terras #11–12", "O nascimento de uma única Terra unificada e um novo universo DC", "1986", "Crisis on Infinite Earths #11")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("ponto de ignicao", "ponto de ignição", "flashpoint", "flashpoint dc"),
            trail = DiscoveredReadingTrail(
                title = "Ponto de Ignição (Flashpoint)",
                universeOrPublisher = "DC Comics",
                summary = "Barry Allen acorda em uma linha do tempo sombria onde a Liga da Justiça nunca existiu, Thomas Wayne é o Batman e Amazonas e Atlantes levam o mundo à beira do apocalipse.",
                coverUrl = null,
                sourceQuery = "Flashpoint DC",
                steps = listOf(
                    step(0, "1. Prólogo", "Flash #9–12 (Estrada para o Ponto de Ignição)", "O Flash Reverso manipula o passado de Barry Allen", "2011", "Road to Flashpoint"),
                    step(1, "2. Principal", "Ponto de Ignição #1–2 (Flashpoint)", "Barry sem poderes busca ajuda do Batman de Thomas Wayne", "2011", "Flashpoint #1"),
                    step(2, "3. Tie-in", "Flashpoint: Batman — Cavaleiro da Vingança #1–3", "A trágica origem de Thomas e Martha Wayne nesta realidade", "2011", "Flashpoint Batman Knight of Vengeance"),
                    step(3, "2. Principal", "Ponto de Ignição #3–4", "Ciborgue e o resgate do Projeto Superman", "2011", "Flashpoint #3"),
                    step(4, "4. Epílogo", "Ponto de Ignição #5", "A corrida final pelo tempo e a carta de Thomas Wayne para Bruce", "2011", "Flashpoint #5")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("noite mais densa", "blackest night", "lanterna verde", "a noite mais densa"),
            trail = DiscoveredReadingTrail(
                title = "A Noite Mais Densa",
                universeOrPublisher = "DC Comics",
                summary = "Os anéis negros da Morte descem sobre o Universo DC, erguendo heróis e vilões falecidos como Lanternas Negros enquanto todas as sete Tropas do espectro emocional se unem.",
                coverUrl = null,
                sourceQuery = "A Noite Mais Densa DC",
                steps = listOf(
                    step(0, "1. Prólogo", "Lanterna Verde: A Guerra dos Anéis & Prólogo #0", "A profecia da Noite Mais Densa e o despertar de Mão Negra", "2009", "Blackest Night #0"),
                    step(1, "2. Principal", "A Noite Mais Densa #1–3", "Os mortos se levantam por toda a Terra e em Oa", "2009", "Blackest Night #1"),
                    step(2, "3. Tie-in", "Lanterna Verde #43–50 & Tropa dos Lanternas Verdes", "Hal Jordan reúne as sete luzes do espectro emocional", "2009", "Green Lantern Blackest Night"),
                    step(3, "2. Principal", "A Noite Mais Densa #4–6", "Nekron chega à Terra e os heróis recebem anéis temporários", "2010", "Blackest Night #4"),
                    step(4, "4. Epílogo", "A Noite Mais Densa #7–8 & O Dia Mais Claro", "A luz branca da vida derrota Nekron", "2010", "Blackest Night #7")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("batman", "batman ano um", "longo dia das bruxas", "queda do morcego", "cavaleiro das trevas", "piada mortal"),
            trail = DiscoveredReadingTrail(
                title = "Batman: Saga Clássica Definitiva",
                universeOrPublisher = "DC Comics",
                summary = "A cronologia essencial do Cavaleiro das Trevas: do primeiro ano em Gotham às maiores obras-primas contra Coringa, Duas-Caras, Bane e o futuro sombrio de Frank Miller.",
                coverUrl = null,
                sourceQuery = "Batman Saga Clássica DC",
                steps = listOf(
                    step(0, "1. Prólogo", "Batman: Ano Um (Year One)", "A chegada de Bruce Wayne e Jim Gordon a uma Gotham corrupta", "1987", "Batman Year One"),
                    step(1, "2. Principal", "Batman: O Longo Dia das Bruxas (The Long Halloween)", "Um assassino age em cada feriado e nasce o Duas-Caras", "1996", "Batman The Long Halloween"),
                    step(2, "2. Principal", "Batman: Vitória Sombria (Dark Victory)", "A continuação direta e a origem de Dick Grayson como Robin", "1999", "Batman Dark Victory"),
                    step(3, "2. Principal", "Batman: A Piada Mortal (The Killing Joke)", "Um dia ruim segundo o Coringa e o impacto em Barbara Gordon", "1988", "Batman The Killing Joke"),
                    step(4, "2. Principal", "Batman: A Queda do Morcego (Knightfall)", "Bane quebra o Batman e Azrael assume o manto", "1993", "Batman Knightfall"),
                    step(5, "2. Principal", "Batman: Silêncio (Hush) & A Corte das Corujas", "Mistérios modernos que desafiam toda a Bat-Família", "2002", "Batman Hush"),
                    step(6, "4. Epílogo", "Batman: O Cavaleiro das Trevas (The Dark Knight Returns)", "Bruce Wayne sai da aposentadoria aos 55 anos em um futuro distópico", "1986", "The Dark Knight Returns")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("reino do amanha", "reino do amanhã", "kingdom come", "alex ross"),
            trail = DiscoveredReadingTrail(
                title = "Reino do Amanhã (Kingdom Come)",
                universeOrPublisher = "DC Comics",
                summary = "A obra-prima pintada por Alex Ross e escrita por Mark Waid: uma nova geração de heróis imprudentes leva o mundo ao caos, forçando Superman, Batman e Mulher-Maravilha a retornarem.",
                coverUrl = null,
                sourceQuery = "Reino do Amanhã DC",
                steps = listOf(
                    step(0, "2. Principal", "Reino do Amanhã #1 (Estranho Visitante)", "O pastor Norman McCay testemunha a crise da nova geração de meta-humanos", "1996", "Kingdom Come #1"),
                    step(1, "2. Principal", "Reino do Amanhã #2 (Verdade e Justiça)", "Superman retorna e recria a Liga da Justiça, enquanto Batman age nas sombras", "1996", "Kingdom Come #2"),
                    step(2, "2. Principal", "Reino do Amanhã #3 (Lá no Céu)", "O Gulag, a conspiração de Lex Luthor e o conflito iminente", "1996", "Kingdom Come #3"),
                    step(3, "4. Epílogo", "Reino do Amanhã #4 (Uma Batalha Interminável)", "O Armagedom meta-humano e a redenção final dos heróis", "1996", "Kingdom Come #4")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("sandman", "morpheus", "neil gaiman", "sandman vertigo"),
            trail = DiscoveredReadingTrail(
                title = "Sandman (Neil Gaiman)",
                universeOrPublisher = "DC / Vertigo",
                summary = "A jornada completa de Sonho dos Perpétuos após 70 anos de cativeiro, reconstruindo o Sonhar em uma das maiores séries literárias dos quadrinhos.",
                coverUrl = null,
                sourceQuery = "Sandman Vertigo",
                steps = listOf(
                    step(0, "1. Prólogo", "Sandman Vol. 1: Prelúdios e Noturnos (#1–8)", "A fuga de Morpheus e a busca por seus três artefatos de poder", "1989", "Sandman Preludes and Nocturnes"),
                    step(1, "2. Principal", "Sandman Vol. 2: A Casa de Bonecas (#9–16)", "Rose Walker, o Vórtice dos Sonhos e o Coríntio", "1990", "Sandman The Doll's House"),
                    step(2, "2. Principal", "Sandman Vol. 3: Terra dos Sonhos (#17–20)", "Contos inesquecíveis, incluindo Sonho de uma Noite de Verão", "1990", "Sandman Dream Country"),
                    step(3, "2. Principal", "Sandman Vol. 4: Estação das Brumas (#21–28)", "Lúcifer abandona o Inferno e entrega a chave a Sonho", "1991", "Sandman Season of Mists"),
                    step(4, "2. Principal", "Sandman Vol. 5–6: Um Jogo de Você & Fábulas e Reflexões (#29–40)", "Novas jornadas pelo Sonhar e encontros históricos", "1992", "Sandman A Game of You"),
                    step(5, "2. Principal", "Sandman Vol. 7–8: Vidas Breves & Fim dos Mundos (#41–56)", "Sonho e Delírio procuram Destruição", "1993", "Sandman Brief Lives"),
                    step(6, "4. Epílogo", "Sandman Vol. 9–10: Entes Queridos & Despertar (#57–75)", "As Bondosas cobram o preço do destino de Morpheus", "1995", "Sandman The Kindly Ones")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("invencivel", "invencível", "invincible", "mark grayson"),
            trail = DiscoveredReadingTrail(
                title = "Invencível (Robert Kirkman)",
                universeOrPublisher = "Image Comics",
                summary = "Mark Grayson herda os poderes de seu pai, o herói mais poderoso da Terra — até descobrir a verdade brutal sobre o Império Viltrumita.",
                coverUrl = null,
                sourceQuery = "Invencível Image Comics",
                steps = listOf(
                    step(0, "1. Prólogo", "Invencível #1–13 (Questão de Família / A Verdade)", "O despertar dos poderes de Mark e o segredo de Omni-Man", "2003", "Invincible #1"),
                    step(1, "2. Principal", "Invencível #14–33 (Planeta Thraxa & Guerra)", "Reencontro com Nolan e a chegada de Angstrom Levy", "2005", "Invincible #14"),
                    step(2, "2. Principal", "Invencível #34–65 (A Guerra Invencível & Conquista)", "Variantes malignas e a batalha lendária contra Conquest", "2009", "Invincible #60"),
                    step(3, "2. Principal", "Invencível #66–78 (A Guerra Viltrumita)", "A aliança contra o Império Viltrumita liderado por Thragg", "2010", "Invincible Viltrumite War"),
                    step(4, "2. Principal", "Invencível #79–114 (Reinvenção & Mundo Novo)", "Dinosaurus, Rex/Robot e decisões impossíveis", "2013", "Invincible #100"),
                    step(5, "4. Epílogo", "Invencível #115–144 (O Fim de Todas as Coisas)", "O confronto final contra Thragg e o legado de Mark Grayson", "2018", "Invincible #144")
                )
            )
        ),
        CuratedEntry(
            aliases = listOf("watchmen", "alan moore", "rorschach", "dr manhattan"),
            trail = DiscoveredReadingTrail(
                title = "Watchmen",
                universeOrPublisher = "DC / Vertigo",
                summary = "Em uma Guerra Fria alternativa, o assassinato do Comediante faz Rorschach investigar uma conspiração que ameaça toda a humanidade.",
                coverUrl = null,
                sourceQuery = "Watchmen",
                steps = listOf(
                    step(0, "1. Prólogo", "Watchmen #1–3 (À Meia-Noite Todos os Agentes)", "O assassinato do Comediante e o exílio do Dr. Manhattan", "1986", "Watchmen #1"),
                    step(1, "2. Principal", "Watchmen #4–6 (O Relojoeiro & O Abismo)", "A origem do Dr. Manhattan e a mente de Rorschach", "1986", "Watchmen #4"),
                    step(2, "2. Principal", "Watchmen #7–9 (Irmão dos Dragões & Marte)", "Coruja, Espectral e a revelação em Marte", "1987", "Watchmen #7"),
                    step(3, "4. Epílogo", "Watchmen #10–12 (Karnak & Um Mundo Mais Forte)", "O plano de Ozymandias e o destino do diário de Rorschach", "1987", "Watchmen #10")
                )
            )
        )
    )

    val all: List<DiscoveredReadingTrail> = entries.map { it.trail }

    /**
     * Finds a matching curated reading trail for any Portuguese or English saga query.
     */
    fun findCuratedTrail(query: String): DiscoveredReadingTrail? {
        val normQuery = SmartFolderMatcher.normalizeForComparison(query)
        if (normQuery.isBlank()) return null

        // 1. Direct substring match on any alias or trail title
        for (entry in entries) {
            val normTitle = SmartFolderMatcher.normalizeForComparison(entry.trail.title)
            if (normQuery == normTitle || normTitle.contains(normQuery) || normQuery.contains(normTitle)) {
                return entry.trail
            }
            for (alias in entry.aliases) {
                val normAlias = SmartFolderMatcher.normalizeForComparison(alias)
                if (normQuery == normAlias || normQuery.contains(normAlias) || (normQuery.length >= 4 && normAlias.contains(normQuery))) {
                    return entry.trail
                }
            }
        }

        // 2. Fuzzy similarity fallback
        var best: DiscoveredReadingTrail? = null
        var bestScore = 0.72
        for (entry in entries) {
            val candidates = listOf(entry.trail.title) + entry.aliases
            for (cand in candidates) {
                val score = SmartFolderMatcher.similarityScore(normQuery, SmartFolderMatcher.normalizeForComparison(cand))
                if (score > bestScore) {
                    bestScore = score
                    best = entry.trail
                }
            }
        }
        return best
    }
}
