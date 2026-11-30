"""
ApexCore — NLP Sentiment Analyzer
==================================
Extracts sentiment scores from financial news headlines using
NLTK's VADER (Valence Aware Dictionary for sEntiment Reasoning),
which is specifically tuned for social-media / financial text.

VADER is pre-installed on Kaggle kernels — no extra downloads needed.
"""

import nltk
import pandas as pd
import numpy as np

# Download VADER lexicon (idempotent — safe to call multiple times)
nltk.download("vader_lexicon", quiet=True)

from nltk.sentiment.vader import SentimentIntensityAnalyzer


class FinancialSentimentAnalyzer:
    """
    Wraps VADER and provides batch-processing helpers
    tailored for financial headline DataFrames.
    """

    def __init__(self):
        self._sia = SentimentIntensityAnalyzer()

        # Augment VADER lexicon with finance-specific terms
        finance_lexicon = {
            "bull": 2.0, "bullish": 2.5, "rally": 2.0, "upgrade": 1.8,
            "beat": 1.5, "beats": 1.5, "exceeded": 1.5, "surged": 2.0,
            "soared": 2.5, "breakout": 1.8, "upside": 1.5, "outperform": 2.0,
            "bear": -2.0, "bearish": -2.5, "crash": -3.0, "downgrade": -1.8,
            "miss": -1.5, "missed": -1.5, "plunged": -2.5, "tumbled": -2.0,
            "selloff": -2.5, "sell-off": -2.5, "downside": -1.5,
            "underperform": -2.0, "recession": -2.5, "default": -2.0,
            "bankruptcy": -3.0, "fraud": -3.5, "lawsuit": -1.5,
            "dividend": 1.0, "buyback": 1.5, "acquisition": 0.8,
            "merger": 0.5, "ipo": 0.5, "guidance": 0.3,
            "inflation": -1.0, "volatile": -0.8, "volatility": -0.8,
        }
        self._sia.lexicon.update(finance_lexicon)

    def score_text(self, text: str) -> dict:
        """Return VADER polarity scores for a single text string."""
        if not isinstance(text, str) or not text.strip():
            return {"neg": 0.0, "neu": 1.0, "pos": 0.0, "compound": 0.0}
        return self._sia.polarity_scores(text)

    def score_dataframe(
        self, df: pd.DataFrame, text_column: str = "headline"
    ) -> pd.DataFrame:
        """
        Adds sentiment columns to a DataFrame containing text.

        Parameters
        ----------
        df : DataFrame with a text column (headlines / news titles).
        text_column : Name of the column containing text.

        Returns
        -------
        DataFrame with added columns:
            sentiment_neg, sentiment_neu, sentiment_pos, sentiment_compound
        """
        scores = df[text_column].apply(self.score_text).apply(pd.Series)
        scores.columns = [f"sentiment_{c}" for c in scores.columns]
        return pd.concat([df, scores], axis=1)

    def aggregate_daily_sentiment(
        self,
        df: pd.DataFrame,
        date_column: str = "date",
        text_column: str = "headline",
    ) -> pd.DataFrame:
        """
        Aggregates multiple headlines per day into a single daily
        sentiment vector using mean compound + headline count.

        Returns
        -------
        DataFrame indexed by date with columns:
            sentiment_mean, sentiment_std, sentiment_min, sentiment_max,
            headline_count, sentiment_positive_ratio
        """
        df = df.copy()
        df["_compound"] = df[text_column].apply(
            lambda t: self.score_text(t)["compound"]
        )
        agg = df.groupby(date_column)["_compound"].agg(
            sentiment_mean="mean",
            sentiment_std="std",
            sentiment_min="min",
            sentiment_max="max",
            headline_count="count",
        )
        # Ratio of positive headlines (compound > 0.05)
        pos_ratio = df.groupby(date_column)["_compound"].apply(
            lambda s: (s > 0.05).mean()
        )
        agg["sentiment_positive_ratio"] = pos_ratio
        agg["sentiment_std"] = agg["sentiment_std"].fillna(0)
        return agg.reset_index()
